package com.expense_management_service.service.impl;

import com.expense_management_service.common.exception.ResourceNotFoundException;
import com.expense_management_service.dto.response.NotificationResponse;
import com.expense_management_service.dto.response.PageResponse;
import com.expense_management_service.entity.Notification;
import com.expense_management_service.entity.NotificationRead;
import com.expense_management_service.enums.NotificationCategory;
import com.expense_management_service.mapper.NotificationMapper;
import com.expense_management_service.repository.NotificationReadRepository;
import com.expense_management_service.repository.NotificationRepository;
import com.expense_management_service.security.CurrentUser;
import com.expense_management_service.security.CurrentUserService;
import com.expense_management_service.service.NotificationDraft;
import com.expense_management_service.service.NotificationService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.messaging.simp.SimpMessagingTemplate;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.StringUtils;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
@Transactional
public class NotificationServiceImpl implements NotificationService {

    /** Personal notifications: {@code /user/queue/notifications}. */
    public static final String USER_QUEUE = "/queue/notifications";
    /** Team inboxes: {@code /topic/notifications.<ROLE>} (subscription restricted to holders of that role). */
    public static final String ROLE_TOPIC_PREFIX = "/topic/notifications.";

    /** Never matches a real role - keeps "in :roles" valid for users with no team inbox. */
    private static final String NO_ROLE = "__NONE__";
    private static final Set<String> TEAM_ROLES = Set.of(ROLE_FINANCE, ROLE_AP, ROLE_ADMIN);

    private final NotificationRepository notificationRepository;
    private final NotificationReadRepository notificationReadRepository;
    private final NotificationMapper notificationMapper;
    private final CurrentUserService currentUserService;
    private final SimpMessagingTemplate messagingTemplate;

    // ------------------------------------------------------------------ producing

    @Override
    public void notifyEmployee(String employeeId, NotificationDraft draft) {
        if (!StringUtils.hasText(employeeId)) return;
        Notification saved = notificationRepository.save(build(draft).employeeId(employeeId).isRead(false).build());
        afterCommit(() -> messagingTemplate.convertAndSendToUser(employeeId, USER_QUEUE, notificationMapper.toResponse(saved, false)));
    }

    @Override
    public void notifyRole(String role, NotificationDraft draft) {
        String normalized = role.toUpperCase(Locale.ROOT);
        Notification saved = notificationRepository.save(build(draft).recipientRole(normalized).build());
        afterCommit(() -> messagingTemplate.convertAndSend(ROLE_TOPIC_PREFIX + normalized, notificationMapper.toResponse(saved, false)));
    }

    private Notification.NotificationBuilder build(NotificationDraft d) {
        return Notification.builder()
                .category(d.category())
                .eventType(d.eventType())
                .notificationType(d.eventType())
                .title(fit(d.title(), TEXT_COLUMN_MAX))
                .message(fitBytes(d.message(), MESSAGE_COLUMN_MAX_BYTES))
                .reportId(d.reportId())
                .reportNumber(d.reportNumber())
                .actorName(d.actorName())
                .amount(d.amount())
                .currencyCode(d.currencyCode())
                .statusLabel(d.statusLabel())
                .actionLabel(d.actionLabel())
                .link(d.link())
                .sentAt(LocalDateTime.now());
    }

    /**
     * Longest title/message stored. The entity maps message as TEXT, but Flyway is disabled and the shared DB still
     * has the original VARCHAR(255) columns, so a longer text fails the insert and rolls back the whole workflow
     * action (e.g. issuing a card). Cut long text at a word boundary with an ellipsis instead.
     */
    static final int TEXT_COLUMN_MAX = 255;

    static String fit(String text, int max) {
        if (text == null || text.length() <= max) return text;
        int cut = text.lastIndexOf(' ', max - 1);
        if (cut < max / 2) cut = max - 1;
        return text.substring(0, cut).stripTrailing() + "\u2026";
    }

    /**
     * {@code notification.message} on the shared DB is a TINYTEXT: at most 255 <em>bytes</em>, not characters. In
     * utf8mb4, characters such as "•" (masked card numbers), "·" and "–" take 3 bytes, so a message
     * under 255 characters can still be too long ("Data too long for column 'message'").
     */
    static final int MESSAGE_COLUMN_MAX_BYTES = 255;

    private static final String ELLIPSIS = "\u2026";

    /**
     * {@code text} cut so its UTF-8 form fits in {@code maxBytes}: at a word boundary when one is in the second half,
     * with an ellipsis. Never splits a character.
     */
    static String fitBytes(String text, int maxBytes) {
        if (text == null || utf8Length(text) <= maxBytes) return text;
        int budget = maxBytes - utf8Length(ELLIPSIS);
        int end = 0;
        int used = 0;
        while (end < text.length()) {
            int cp = text.codePointAt(end);
            int size = utf8Length(new String(Character.toChars(cp)));
            if (used + size > budget) break;
            used += size;
            end += Character.charCount(cp);
        }
        int cut = text.lastIndexOf(' ', end);
        if (cut < end / 2) cut = end;
        return text.substring(0, cut).stripTrailing() + ELLIPSIS;
    }

    private static int utf8Length(String text) {
        return text.getBytes(java.nio.charset.StandardCharsets.UTF_8).length;
    }

    /** The push goes out only once the notification row is committed, so a client refetch finds it. */
    private void afterCommit(Runnable push) {
        Runnable safe = () -> {
            try {
                push.run();
            } catch (Exception ex) {
                log.warn("Live notification push failed - the recipient will see it on next fetch", ex);
            }
        };
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    safe.run();
                }
            });
        } else {
            safe.run();
        }
    }

    // ------------------------------------------------------------------ reading

    @Override
    @Transactional(readOnly = true)
    public PageResponse<NotificationResponse> search(String readFilter, NotificationCategory category, String eventType,
                                                     LocalDate from, LocalDate to, String q, int page, int size) {
        String me = reader();
        Set<String> roles = teamRoles();
        String filter = readFilter == null ? "all" : readFilter.toLowerCase(Locale.ROOT);
        if (!Set.of("all", "read", "unread").contains(filter)) {
            throw new IllegalArgumentException("readFilter must be all, read or unread");
        }
        Page<Notification> result = notificationRepository.search(me, roles, category,
                StringUtils.hasText(eventType) ? eventType : null,
                from != null ? from.atStartOfDay() : null,
                to != null ? to.plusDays(1).atStartOfDay() : null,
                StringUtils.hasText(q) ? "%" + q.trim().toLowerCase(Locale.ROOT) + "%" : null,
                filter, PageRequest.of(page, size));

        List<UUID> teamIds = result.getContent().stream()
                .filter(n -> n.getRecipientRole() != null).map(Notification::getNotificationId).toList();
        Set<UUID> readTeamIds = teamIds.isEmpty() ? Set.of() : notificationReadRepository.findReadIds(me, teamIds);

        return PageResponse.of(result.map(n -> notificationMapper.toResponse(n,
                n.getRecipientRole() != null ? readTeamIds.contains(n.getNotificationId()) : Boolean.TRUE.equals(n.getIsRead()))));
    }

    @Override
    @Transactional(readOnly = true)
    public long unreadCount() {
        return notificationRepository.countUnread(reader(), teamRoles());
    }

    @Override
    public void markRead(UUID notificationId) {
        String me = reader();
        Notification n = notificationRepository.findById(notificationId)
                .orElseThrow(() -> new ResourceNotFoundException("Notification not found with id: " + notificationId));
        if (n.getEmployeeId() != null) {
            if (!n.getEmployeeId().equals(me)) throw new AccessDeniedException("Not your notification");
            n.setIsRead(true);
            notificationRepository.save(n);
        } else {
            if (!teamRoles().contains(n.getRecipientRole())) throw new AccessDeniedException("Not your notification");
            if (!notificationReadRepository.existsById(new NotificationRead.Key(notificationId, me))) {
                notificationReadRepository.save(new NotificationRead(notificationId, me, LocalDateTime.now()));
            }
        }
    }

    @Override
    public int markAllRead() {
        String me = reader();
        int personal = notificationRepository.markAllPersonalRead(me);
        LocalDateTime now = LocalDateTime.now();
        List<NotificationRead> team = notificationRepository.findUnreadTeamIds(me, teamRoles()).stream()
                .map(id -> new NotificationRead(id, me, now)).toList();
        notificationReadRepository.saveAll(team);
        return personal + team.size();
    }

    /**
     * Who is reading: the employee ID, or (for accounts whose token carries none, e.g. some Finance logins) the email
     * the actor ID falls back to. Read receipts on team notifications are keyed by it, so it must never be null.
     */
    private String reader() {
        return currentUserService.getActorId();
    }

    /** The caller's team inboxes, from their JWT roles (SUPER_ADMIN reads the ADMIN inbox). */
    private Set<String> teamRoles() {
        CurrentUser user = currentUserService.getCurrentUser();
        Set<String> roles = new HashSet<>();
        if (user.roles() != null) {
            user.roles().forEach(r -> {
                String upper = r.toUpperCase(Locale.ROOT);
                if (TEAM_ROLES.contains(upper)) roles.add(upper);
                if ("SUPER_ADMIN".equals(upper)) roles.add(ROLE_ADMIN);
            });
        }
        if (roles.isEmpty()) roles.add(NO_ROLE);
        return roles;
    }
}
