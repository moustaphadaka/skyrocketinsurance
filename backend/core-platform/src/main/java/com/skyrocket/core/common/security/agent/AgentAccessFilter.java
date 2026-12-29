package com.skyrocket.core.common.security.agent;

import com.skyrocket.core.common.web.ProblemFactory;
import com.skyrocket.core.common.web.TraceIds;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.Remediation;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Limite les jetons d'agent IA (§9.7, §9.8) : un jeton dont le client ({@code azp}) est un agent connu n'ouvre que les
 * opérations des contrats dont le risque reste dans sa limite (au P0 : read et low). Une opération inconnue des
 * contrats est refusée. Un agent arrêté est refusé partout. Chaque appel admis est journalisé : agent, utilisateur,
 * outil MCP ({@code X-Agent-Tool}), intention ({@code X-Agent-Intent}), opération et trace.
 *
 * <p>La limite tient dans le cœur : un agent qui contourne la passerelle MCP n'a pas plus de droits.
 */
public class AgentAccessFilter extends OncePerRequestFilter {

    public static final String TOOL_HEADER = "X-Agent-Tool";
    public static final String INTENT_HEADER = "X-Agent-Intent";

    private static final Logger LOG = LoggerFactory.getLogger(AgentAccessFilter.class);

    private final AgentProperties agents;
    private final OperationRiskCatalog operations;
    private final ProblemFactory problems;

    public AgentAccessFilter(AgentProperties agents, OperationRiskCatalog operations, ProblemFactory problems) {
        this.agents = agents;
        this.operations = operations;
        this.problems = problems;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        if (!(SecurityContextHolder.getContext().getAuthentication() instanceof JwtAuthenticationToken token)) {
            chain.doFilter(request, response);
            return;
        }
        String clientId = token.getToken().getClaimAsString("azp");
        AgentProperties.Client agent = clientId == null ? null : agents.clients().get(clientId);
        if (agent == null) {
            chain.doFilter(request, response);
            return;
        }
        if (!agent.enabled()) {
            problems.write(disabled(clientId), request, response);
            return;
        }
        String path = request.getRequestURI().substring(request.getContextPath().length());
        Optional<OperationRiskCatalog.Operation> operation = operations.find(request.getMethod(), path);
        if (operation.isEmpty() || !agent.maxRisk().allows(operation.get().risk())) {
            problems.write(notAllowed(operation, agent.maxRisk()), request, response);
            return;
        }
        LOG.info(
                "Appel d'agent IA : agent={} utilisateur={} outil={} intention={} opération={} trace={}",
                clientId,
                token.getToken().getSubject(),
                header(request, TOOL_HEADER),
                header(request, INTENT_HEADER),
                operation.get().operationId(),
                TraceIds.of(request));
        chain.doFilter(request, response);
    }

    private static String header(HttpServletRequest request, String name) {
        String value = request.getHeader(name);
        return value == null || value.isBlank() ? "-" : value.strip().replaceAll("[\\r\\n]", " ");
    }

    private static BusinessException disabled(String clientId) {
        return new BusinessException(
                ErrorCode.AGENT_DISABLED,
                LocalizedMessage.of(
                        "L'agent IA « %s » est arrêté : ses accès sont suspendus.".formatted(clientId),
                        "AI agent \"%s\" is stopped: its access is suspended.".formatted(clientId)),
                List.of(),
                List.of(askAHuman()));
    }

    private static BusinessException notAllowed(Optional<OperationRiskCatalog.Operation> operation, AgentRisk limit) {
        String name = operation.map(OperationRiskCatalog.Operation::operationId).orElse("inconnue");
        String risk = operation.map(found -> found.risk().name().toLowerCase(java.util.Locale.ROOT)).orElse("inconnu");
        String max = limit.name().toLowerCase(java.util.Locale.ROOT);
        return new BusinessException(
                ErrorCode.AGENT_ACTION_NOT_ALLOWED,
                LocalizedMessage.of(
                        "Un agent IA ne peut pas appeler l'opération %s (risque %s, limite %s).".formatted(name, risk, max),
                        "An AI agent cannot call operation %s (risk %s, limit %s).".formatted(name, risk, max)),
                List.of(),
                List.of(askAHuman()));
    }

    private static Remediation askAHuman() {
        return new Remediation(
                "ASK_A_HUMAN",
                LocalizedMessage.of(
                        "Faites réaliser cette action par un utilisateur dans l'application SkyRocket.",
                        "Ask a user to perform this action in the SkyRocket application."),
                null,
                null);
    }
}
