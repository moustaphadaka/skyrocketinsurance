package com.skyrocket.core.common.security;

import com.skyrocket.core.common.web.ProblemFactory;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.server.resource.web.BearerTokenAuthenticationEntryPoint;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * Réponse 401 au format RFC 9457 : jeton absent, expiré ou invalide. L'en-tête {@code WWW-Authenticate}
 * suit RFC 6750 ; la piste de résolution indique où obtenir un jeton (RFC 9728).
 */
@Component
public class ProblemAuthenticationEntryPoint implements AuthenticationEntryPoint {

    private final BearerTokenAuthenticationEntryPoint bearer = new BearerTokenAuthenticationEntryPoint();
    private final ProblemFactory problems;
    private final ObjectMapper json;

    public ProblemAuthenticationEntryPoint(ProblemFactory problems, ObjectMapper json) {
        this.problems = problems;
        this.json = json;
    }

    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException exception)
            throws IOException {
        bearer.commence(request, response, exception);
        var body = problems.body(
                ErrorCode.AUTHENTICATION_REQUIRED,
                LocalizedMessage.of("Un jeton d'accès valide est requis.", "A valid access token is required."),
                List.of(),
                List.of(new Remediation(
                        "obtainToken",
                        LocalizedMessage.of(
                                "Obtenir un jeton auprès du serveur d'autorisation indiqué par la ressource.",
                                "Obtain a token from the authorization server named by the resource."),
                        "GET",
                        "/.well-known/oauth-protected-resource")),
                request);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), body);
    }
}
