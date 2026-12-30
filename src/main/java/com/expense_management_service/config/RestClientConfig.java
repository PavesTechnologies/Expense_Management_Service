package com.expense_management_service.config;

import com.expense_management_service.security.SecurityConstants;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.net.http.HttpClient;
import java.util.Optional;

/**
 * Configures the {@link RestClient}s used by the various integration clients.
 * <p>
 * Every client here — {@code umsRestClient}, {@code employeeOnboardingRestClient},
 * {@code pmsRestClient} and {@code rmsRestClient} — forwards the caller's own {@code
 * Authorization} bearer token (the UMS-issued one XMS itself already validated), so the
 * downstream service authorizes the original end user; XMS never mints, caches, or stores a token.
 */
@Slf4j
@Configuration
@RequiredArgsConstructor
public class RestClientConfig {

    private final UmsProperties umsProperties;
    private final EmployeeOnboardingProperties employeeOnboardingProperties;
    private final PmsProperties pmsProperties;
    private final RmsProperties rmsProperties;

    @Bean
    public RestClient umsRestClient() {
        return RestClient.builder()
                .baseUrl(umsProperties.baseUrl())
                .requestInterceptor((request, body, execution) -> {
                    Optional<String> incomingAuth = getIncomingAuthorizationHeader();
                    incomingAuth.ifPresent(auth -> request.getHeaders().set(HttpHeaders.AUTHORIZATION, auth));

                    // TEMPORARY DIAGNOSTIC LOGGING — remove once the UMS 401 is root-caused.
                    log.debug("[UMS-OUT] {} {}", request.getMethod(), request.getURI());
                    log.debug("[UMS-OUT] incoming Authorization header present: {}", incomingAuth.isPresent());
                    incomingAuth.ifPresent(auth ->
                            log.debug("[UMS-OUT] incoming Authorization (first 27 chars): {}...",
                                    auth.substring(0, Math.min(27, auth.length()))));
                    log.debug("[UMS-OUT] outgoing Authorization header set: {}",
                            request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION) != null);

                    return execution.execute(request, body);
                })
                .build();
    }

    /**
     * RestClient for Employee Onboarding, which owns Department master data (see {@code DepartmentClient}).
     * Forwards the caller's own bearer token, same as {@link #umsRestClient()}.
     * <p>
     * <b>Confirmed root cause (captured via temporary diagnostics, now removed):</b>
     * {@code GET /ems/masters/departments} responds {@code 307 Temporary Redirect} with
     * {@code Location: http://ec2-13-207-112-154.ap-south-1.compute.amazonaws.com/ems/masters/departments/}
     * and an empty body. With no explicit {@code requestFactory}, {@code RestClient.builder()}
     * fell back to the JDK's {@link JdkClientHttpRequestFactory}, whose default
     * {@link HttpClient} does not follow redirects — so XMS received the raw, empty-bodied
     * 307 itself. Spring's default error handler never flags 3xx as an error, so no
     * exception was thrown either; {@code .body(...)} on that empty response returned
     * {@code null}. Postman/browsers follow redirects transparently by default, which is
     * why the same call "worked" there.
     * <p>
     * The {@link HttpClient} below is built explicitly with
     * {@link HttpClient.Redirect#ALWAYS} rather than {@code NORMAL}: the captured
     * {@code Location} redirects from an HTTPS URL to a plain-HTTP URL, and the JDK's
     * {@code NORMAL} policy is documented to follow every redirect <em>except</em> an
     * HTTPS-to-HTTP downgrade (a deliberate protocol-downgrade guard) — so {@code NORMAL}
     * would reproduce that same null-body symptom against this specific endpoint.
     * <p>
     * <b>Following the redirect is not enough, and must not be relied on.</b> That
     * {@code Location} points at a <em>different origin</em>, and the JDK client strips the
     * {@code Authorization} header on a cross-origin redirect (deliberately — it must not leak
     * a bearer token to another host, least of all over plain HTTP). The followed request
     * therefore arrived unauthenticated and EOS answered
     * {@code 401 "Missing or invalid Authorization header"}, which surfaced as every department
     * being named "Unknown department" on the finance dashboard. The real fix belongs in the
     * caller: request EOS's canonical, trailing-slash path so no redirect happens at all (see
     * {@code DepartmentClientImpl#getAllDepartments()}). {@code Redirect.ALWAYS} stays only as a
     * net for unauthenticated, same-origin redirects.
     */
    @Bean
    public RestClient employeeOnboardingRestClient() {
        HttpClient jdkHttpClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .build();

        return RestClient.builder()
                .baseUrl(employeeOnboardingProperties.baseUrl())
                .requestFactory(new JdkClientHttpRequestFactory(jdkHttpClient))
                .requestInterceptor((request, body, execution) -> {
                    Optional<String> incomingAuth = getIncomingAuthorizationHeader();
                    incomingAuth.ifPresent(auth -> request.getHeaders().set(HttpHeaders.AUTHORIZATION, auth));
                    return execution.execute(request, body);
                })
                .build();
    }

    /**
     * RestClient for PMS. Forwards the caller's own bearer token, same as {@link #umsRestClient()}
     * — PMS accepts the same {@code GENERAL} role XMS already issues to ordinary employees, so no
     * service account is needed for this one.
     */
    @Bean
    public RestClient pmsRestClient() {
        return RestClient.builder()
                .baseUrl(pmsProperties.baseUrl())
                .requestInterceptor((request, body, execution) -> {
                    Optional<String> incomingAuth = getIncomingAuthorizationHeader();
                    incomingAuth.ifPresent(auth -> request.getHeaders().set(HttpHeaders.AUTHORIZATION, auth));
                    return execution.execute(request, body);
                })
                .build();
    }

    /**
     * RestClient for RMS. Forwards the caller's own bearer token, same as {@link #pmsRestClient()}.
     * RMS's client-lookup endpoints only accept {@code Admin}/{@code Resource_Manager}/{@code
     * Project_Manager} roles, so a caller without one of those gets RMS's 403 (see
     * {@code ClientServiceImpl}).
     */
    @Bean
    public RestClient rmsRestClient() {
        return RestClient.builder()
                .baseUrl(rmsProperties.baseUrl())
                .requestInterceptor((request, body, execution) -> {
                    Optional<String> incomingAuth = getIncomingAuthorizationHeader();
                    incomingAuth.ifPresent(auth -> request.getHeaders().set(HttpHeaders.AUTHORIZATION, auth));
                    return execution.execute(request, body);
                })
                .build();
    }

    private Optional<String> getIncomingAuthorizationHeader() {
        if (!(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes servletAttributes)) {
            return Optional.empty();
        }
        HttpServletRequest request = servletAttributes.getRequest();
        return Optional.ofNullable(request.getHeader(SecurityConstants.AUTHORIZATION_HEADER));
    }
}
