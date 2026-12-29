package com.skyrocket.core.portal;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.org.PublicBrand;
import com.skyrocket.core.org.TenantDirectory;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.policy.PolicyDocument;
import com.skyrocket.core.policy.PolicySummary;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** API de l'espace client (contrat {@code portal.yaml}) ; réponses jamais mises en cache. */
@RestController
class PortalController {

    private final TenantDirectory directory;
    private final SignInService signIn;
    private final PortalTokens tokens;
    private final TrustedDevices devices;
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final PartyService parties;
    private final PortalService portal;

    PortalController(TenantDirectory directory, SignInService signIn, PortalTokens tokens, TrustedDevices devices,
            PartyService parties, PortalService portal) {
        this.directory = directory;
        this.signIn = signIn;
        this.tokens = tokens;
        this.devices = devices;
        this.parties = parties;
        this.portal = portal;
    }

    @GetMapping("/api/v1/portal/{tenant}/brand")
    ResponseEntity<BrandView> getPortalBrand(@PathVariable String tenant) {
        PublicBrand brand = directory.brand(tenant).orElseThrow(() -> unknownTenant(tenant));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new BrandView(brand.code(), brand.name(), brand.primaryColor()));
    }

    @PostMapping("/api/v1/portal/{tenant}/sign-in")
    ResponseEntity<ChallengeView> requestPortalSignInCode(@PathVariable String tenant,
            @RequestBody(required = false) SignInRequest body, HttpServletRequest request) {
        UUID tenantId = tenantId(tenant);
        SignInService.Challenge challenge =
                signIn.start(tenantId, body == null ? null : body.phone(), request.getRemoteAddr());
        return ResponseEntity.status(HttpStatus.ACCEPTED).cacheControl(CacheControl.noStore())
                .body(new ChallengeView(challenge.id(), challenge.expiresAt(), challenge.resendAt()));
    }

    @PostMapping("/api/v1/portal/{tenant}/sign-in/{challengeId}/verify")
    ResponseEntity<SessionView> verifyPortalSignIn(@PathVariable String tenant, @PathVariable UUID challengeId,
            @RequestBody(required = false) VerifyRequest body,
            @RequestHeader(name = HttpHeaders.USER_AGENT, required = false) String userAgent) {
        UUID tenantId = tenantId(tenant);
        tokens.requireAvailable();
        SignInService.VerifiedPhone verified =
                signIn.verify(tenantId, challengeId, body == null ? null : body.code());
        String deviceToken = body != null && Boolean.TRUE.equals(body.trustDevice())
                ? TenantContext.callAs(tenantId, () -> devices.trust(verified.phone(), userAgent))
                : null;
        return session(tokens.issue(tenantId, verified.phone()), deviceToken);
    }

    @PostMapping("/api/v1/portal/{tenant}/sessions/device")
    ResponseEntity<SessionView> createPortalDeviceSession(@PathVariable String tenant,
            @RequestBody(required = false) DeviceRequest body) {
        UUID tenantId = tenantId(tenant);
        tokens.requireAvailable();
        String phone = TenantContext.callAs(tenantId, () -> devices.phoneOf(body == null ? null : body.deviceToken()))
                .orElseThrow(PortalController::untrustedDevice);
        return session(tokens.issue(tenantId, phone), null);
    }

    @PostMapping("/api/v1/portal/sign-out")
    ResponseEntity<Void> closePortalSession(@RequestBody(required = false) DeviceRequest body) {
        PortalSession session = PortalSession.current();
        devices.revoke(body == null ? null : body.deviceToken(), session.phone());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    @GetMapping("/api/v1/portal/me")
    ResponseEntity<MeView> getPortalMe() {
        PortalSession session = PortalSession.current();
        List<PartyView> owned = parties.byPrimaryPhone(session.phone()).stream()
                .map(party -> new PartyView(party.id(), party.displayName()))
                .toList();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new MeView(
                directory.code(session.tenantId()).orElse(null), masked(session.phone()), owned));
    }

    @GetMapping(path = PortalViews.POLICIES, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<PortalViews.PortalPolicy>> listPortalPolicies(
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        String after = page.afterAs(value -> UUID.fromString(value).toString());
        List<PolicySummary> rows = portal.policies(PortalSession.current(), page.fetchSize(), after);
        CursorPage<PolicySummary> policies = CursorPage.of(rows, page, policy -> policy.id().toString(), request);
        String language = Languages.resolve(request);
        Map<String, String> names = new HashMap<>();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new CursorPage<>(
                policies.items().stream().map(policy -> portal.view(policy, language, names)).toList(),
                policies.nextCursor(),
                policies._links()));
    }

    @GetMapping(path = PortalViews.POLICIES + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<PortalViews.PortalPolicyDetail> getPortalPolicy(@PathVariable UUID id,
            HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(portal.policy(PortalSession.current(), id, Languages.resolve(request)));
    }

    @GetMapping(path = PortalViews.POLICIES + "/{id}/documents/{documentId}",
            produces = MediaType.APPLICATION_PDF_VALUE)
    ResponseEntity<byte[]> downloadPortalPolicyDocument(@PathVariable UUID id, @PathVariable UUID documentId) {
        PolicyDocument document = portal.document(PortalSession.current(), id, documentId);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(document.document().mediaType()))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(document.document().fileName()).build().toString())
                .body(document.content());
    }

    private UUID tenantId(String code) {
        return directory.tenantId(code).orElseThrow(() -> unknownTenant(code));
    }

    private static ResponseEntity<SessionView> session(PortalTokens.IssuedToken token, String deviceToken) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new SessionView(token.value(), "Bearer", token.expiresAt(), deviceToken));
    }

    /** Téléphone masqué : indicatif et deux derniers chiffres (+224•••••••34). */
    static String masked(String phone) {
        return phone.substring(0, 4) + "•".repeat(phone.length() - 6) + phone.substring(phone.length() - 2);
    }

    static BusinessException unknownTenant(String code) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucun espace client « " + code + " ».", "No customer portal \"" + code + "\"."));
    }

    private static BusinessException untrustedDevice() {
        return new BusinessException(ErrorCode.DEVICE_NOT_TRUSTED, LocalizedMessage.of(
                "Cet appareil n'est plus reconnu : connectez-vous avec un code.",
                "This device is no longer recognised: sign in with a code."));
    }

    /** Marque publique : code du locataire, nom affiché et couleur principale. */
    record BrandView(String code, String name, String primaryColor) {}

    record SignInRequest(String phone) {}

    record ChallengeView(UUID challengeId, Instant expiresAt, Instant resendAt) {}

    record VerifyRequest(String code, Boolean trustDevice) {}

    record DeviceRequest(String deviceToken) {}

    /** Session ouverte : jeton d'accès, échéance et, une seule fois, le jeton de l'appareil de confiance. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record SessionView(String accessToken, String tokenType, Instant expiresAt, String deviceToken) {}

    record PartyView(UUID id, String displayName) {}

    record MeView(String tenant, String phone, List<PartyView> parties) {}
}
