package com.skyrocket.core.common.security;

import com.skyrocket.core.common.web.ProblemFactory;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/** Réponse 403 au format RFC 9457 (droits insuffisants, requête de vérification CORS refusée…). */
@Component
public class ProblemAccessDeniedHandler implements AccessDeniedHandler {

    private final ProblemFactory problems;
    private final ObjectMapper json;

    public ProblemAccessDeniedHandler(ProblemFactory problems, ObjectMapper json) {
        this.problems = problems;
        this.json = json;
    }

    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException exception)
            throws IOException {
        var body = problems.body(
                ErrorCode.ACCESS_DENIED,
                LocalizedMessage.of(
                        "Vos droits ne permettent pas cette action.", "Your permissions do not allow this action."),
                List.of(),
                List.of(),
                request);
        response.setStatus(ErrorCode.ACCESS_DENIED.status());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        json.writeValue(response.getOutputStream(), body);
    }
}
