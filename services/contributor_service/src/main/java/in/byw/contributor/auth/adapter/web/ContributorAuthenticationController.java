package in.byw.contributor.auth.adapter.web;

import in.byw.contributor.api.ApiResponse;
import in.byw.contributor.api.ApiResponses;
import in.byw.contributor.auth.application.ContributorAuthenticationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.time.Duration;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@Profile("sandbox")
class ContributorAuthenticationController {
    private static final Logger logger = LoggerFactory.getLogger(ContributorAuthenticationController.class);

    private final ContributorAuthenticationService authenticationService;
    private final ContributorLogoutAdapter logoutService;
    private final ContributorSessionAdapter sessions;
    private final CsrfTokenAdapter csrfTokenService;
    private final ApiResponses responses;

    ContributorAuthenticationController(ContributorAuthenticationService authenticationService,
                                        ContributorLogoutAdapter logoutService,
                                        ContributorSessionAdapter sessions,
                                        CsrfTokenAdapter csrfTokenService, ApiResponses responses) {
        this.authenticationService = authenticationService;
        this.logoutService = logoutService;
        this.sessions = sessions;
        this.csrfTokenService = csrfTokenService;
        this.responses = responses;
    }

    record LoginRequest(String email, String password) {}
    record PasswordRequest(String currentPassword, String newPassword) {}
    record SessionResult(boolean authenticated) {}
    record CsrfResult(String token, String headerName) {}

    @PostMapping("/api/v1/contributors/login")
    ApiResponse<SessionResult> login(@RequestBody LoginRequest body, HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "login")
                .addKeyValue("step", "received").log("login_request_received");
        CsrfProtection.require(request, csrfTokenService);
        if (body == null) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "login")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "missing_body")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "login")
                .addKeyValue("step", "input_checked").log("contributor_step");
        var contributor = authenticationService.login(body.email(), body.password());
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "login")
                .addKeyValue("step", "starting_session").log("contributor_step");
        sessions.start(request, contributor, csrfTokenService);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "login")
                .addKeyValue("step", "session_created").log("login_session_created");
        return responses.success("LOGIN_SUCCESSFUL", "Login successful.", new SessionResult(true));
    }

    @GetMapping("/api/v1/contributors/session")
    ApiResponse<SessionResult> session(HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "session")
                .addKeyValue("step", "received").log("session_request_received");
        rejectUnexpectedGetInput(request);
        HttpSession session = request.getSession(false);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "session")
                .addKeyValue("step", "checking_session").log("contributor_step");
        var result = new SessionResult(sessions.isAuthenticated(session));
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "session")
                .addKeyValue("step", "completed").log("session_check_completed");
        return responses.success("SESSION_FETCHED", "Session fetched.", result);
    }

    @PostMapping("/api/v1/contributors/logout")
    ResponseEntity<ApiResponse<Void>> logout(HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "logout")
                .addKeyValue("step", "received").log("logout_request_received");
        rejectUnexpectedPostInput(request);
        HttpSession session = request.getSession(false);
        if (session != null) CsrfProtection.require(request, csrfTokenService);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "logout")
                .addKeyValue("step", "invalidating_session").log("contributor_step");
        logoutService.logout(session);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "logout")
                .addKeyValue("step", "expiring_cookie").log("contributor_step");
        ResponseCookie expiredSessionCookie = ResponseCookie.from("SESSION", "")
                .httpOnly(true).secure(true).sameSite("Lax").path("/").maxAge(Duration.ZERO).build();
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "logout")
                .addKeyValue("step", "prepared").log("logout_cookie_expiration_prepared");
        return ResponseEntity.ok().header("Set-Cookie", expiredSessionCookie.toString())
                .body(responses.success("LOGOUT_SUCCESSFUL", "Logout successful.", null));
    }

    @PutMapping("/api/v1/contributors/me/password")
    ApiResponse<Void> changePassword(@RequestBody PasswordRequest body, HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "changePassword")
                .addKeyValue("step", "received").log("password_change_request_received");
        CsrfProtection.require(request, csrfTokenService);
        UUID contributorId = sessions.requireContributor(request.getSession(false), true);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "changePassword")
                .addKeyValue("step", "session_authorized").log("contributor_step");
        authenticationService.changePassword(contributorId, body == null ? null
                : new ContributorAuthenticationService.PasswordChange(body.currentPassword(), body.newPassword()));
        HttpSession session = request.getSession(false);
        if (session != null) session.invalidate();
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "changePassword")
                .addKeyValue("step", "session_invalidated").log("password_change_session_invalidated");
        return responses.success("PASSWORD_CHANGED", "Password changed.", null);
    }

    @GetMapping("/api/v1/contributors/csrf")
    ApiResponse<CsrfResult> csrf(HttpServletRequest request) {
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "csrf")
                .addKeyValue("step", "received").log("csrf_request_received");
        rejectUnexpectedGetInput(request);
        HttpSession session = request.getSession(true);
        logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "csrf")
                .addKeyValue("step", "preparing_masked_token").log("contributor_step");
        var result = new CsrfResult(csrfTokenService.getOrCreateMaskedToken(session), CsrfTokenAdapter.HEADER_NAME);
        logger.atInfo().addKeyValue("layer", "controller").addKeyValue("operation", "csrf")
                .addKeyValue("step", "prepared").log("csrf_response_prepared");
        return responses.success("CSRF_TOKEN_FETCHED", "CSRF token fetched.", result);
    }

    private static void rejectUnexpectedGetInput(HttpServletRequest request) {
        try {
            if (request.getQueryString() != null || request.getInputStream().read() != -1) {
                logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedGetInput")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (java.io.IOException failure) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedGetInput")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "body_read_failed")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }

    private static void rejectUnexpectedPostInput(HttpServletRequest request) {
        try {
            if (request.getQueryString() != null || request.getInputStream().read() != -1) {
                logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedPostInput")
                        .addKeyValue("step", "rejected").addKeyValue("reason", "unexpected_input")
                        .log("contributor_input_rejected");
                throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
            }
        } catch (java.io.IOException failure) {
            logger.atDebug().addKeyValue("layer", "controller").addKeyValue("operation", "rejectUnexpectedPostInput")
                    .addKeyValue("step", "rejected").addKeyValue("reason", "body_read_failed")
                    .log("contributor_input_rejected");
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST);
        }
    }
}
