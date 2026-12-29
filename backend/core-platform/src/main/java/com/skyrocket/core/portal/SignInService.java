package com.skyrocket.core.portal;

import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.core.messaging.MessageChannel;
import com.skyrocket.core.messaging.OutboundMessages;
import com.skyrocket.core.messaging.TemplatedMessage;
import com.skyrocket.core.org.Branding;
import com.skyrocket.core.party.ContactKind;
import com.skyrocket.core.party.Party;
import com.skyrocket.core.party.PartyService;
import com.skyrocket.core.party.PhoneNumbers;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import com.skyrocket.kernel.error.TooManyRequestsException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.core.task.TaskExecutor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Connexion à l'espace client par code à usage unique (§8.8, ADR-0042). La demande ne dit jamais si le numéro est
 * connu : elle enregistre un défi et répond de la même façon dans tous les cas ; la recherche du client et l'envoi du
 * code, par son canal préféré, se font en arrière-plan, sans effet sur la réponse ni sur son délai. Le code n'est
 * conservé qu'en condensat ; cinq essais faux verrouillent le défi ; un nouveau code remplace l'ancien. Limites : un
 * code par numéro toutes les 60 s et cinq par heure, vingt demandes par heure depuis une même adresse.
 */
@Service
public class SignInService {

    static final String TEMPLATE = "PORTAL_SIGN_IN_CODE";
    static final String PURPOSE = "PORTAL_SIGN_IN";
    private static final Duration HOUR = Duration.ofHours(1);
    private static final Logger LOG = LoggerFactory.getLogger(SignInService.class);

    private final ChallengeRepository challenges;
    private final PortalCodes codes;
    private final PortalProperties properties;
    private final PartyService parties;
    private final OutboundMessages messages;
    private final Branding branding;
    private final TransactionTemplate tx;
    private final TaskExecutor executor;
    private final Clock clock = Clock.systemUTC();

    /** Défi de connexion : à vérifier avant {@code expiresAt} ; un nouveau code peut être demandé à {@code resendAt}. */
    public record Challenge(UUID id, Instant expiresAt, Instant resendAt) {}

    /** Numéro vérifié et clients du locataire dont c'est le téléphone principal (liste vide possible). */
    public record VerifiedPhone(UUID tenantId, String phone, List<UUID> partyIds) {}

    SignInService(ChallengeRepository challenges, PortalCodes codes, PortalProperties properties, PartyService parties,
            OutboundMessages messages, Branding branding, PlatformTransactionManager transactions,
            @Qualifier("applicationTaskExecutor") TaskExecutor executor) {
        this.challenges = challenges;
        this.codes = codes;
        this.properties = properties;
        this.parties = parties;
        this.messages = messages;
        this.branding = branding;
        this.tx = new TransactionTemplate(transactions);
        this.executor = executor;
    }

    /**
     * Demande un code pour ce téléphone (saisie libre, numéro national guinéen accepté) depuis cette adresse :
     * 400 pour un numéro illisible, 429 au-delà des limites, 503 sans clé ; sinon le défi, que le numéro soit connu
     * ou non.
     */
    public Challenge start(UUID tenant, String rawPhone, String clientAddress) {
        codes.requireAvailable();
        String phone = PhoneNumbers.normalize(rawPhone, PhoneNumbers.DEFAULT_COUNTRY).orElseThrow(SignInService::unreadable);
        String addressHash = codes.address(clientAddress);
        Instant now = now();
        String code = codes.draw();
        Challenge challenge = TenantContext.callAs(tenant, () -> tx.execute(status -> {
            challenges.lock(phone);
            limit(phone, addressHash, now);
            challenges.replacePending(phone);
            UUID id = challenges.insert(phone, addressHash, now, now.plus(properties.codeValidity()));
            challenges.codeHash(id, codes.hash(id, code));
            return new Challenge(id, now.plus(properties.codeValidity()), now.plus(properties.resendAfter()));
        }));
        executor.execute(() -> deliver(tenant, challenge.id(), phone, code));
        return challenge;
    }

    /**
     * Vérifie le code d'un défi : 400 {@code INVALID_SIGN_IN_CODE} pour un défi inconnu, déjà utilisé, verrouillé ou
     * remplacé, comme pour un code faux (essai compté, le cinquième verrouille) ; 409 {@code SIGN_IN_CODE_EXPIRED}
     * après la validité.
     */
    public VerifiedPhone verify(UUID tenant, UUID challengeId, String code) {
        codes.requireAvailable();
        Instant now = now();
        Optional<VerifiedPhone> verified = TenantContext.callAs(tenant, () -> tx.execute(status -> {
            Optional<ChallengeRepository.Stored> found = challenges.findForUpdate(challengeId);
            if (found.isEmpty() || found.get().status() != ChallengeRepository.Status.PENDING) {
                return null;
            }
            ChallengeRepository.Stored challenge = found.get();
            if (!now.isBefore(challenge.expiresAt())) {
                return Optional.<VerifiedPhone>empty();
            }
            int attempts = challenge.attempts() + 1;
            if (challenge.known() && codes.matches(challenge.id(), code, challenge.codeHash())) {
                challenges.attempt(challenge.id(), attempts, ChallengeRepository.Status.VERIFIED, now);
                List<UUID> owned = parties.byPrimaryPhone(challenge.phone()).stream().map(Party::id).toList();
                return Optional.of(new VerifiedPhone(tenant, challenge.phone(), owned));
            }
            challenges.attempt(challenge.id(), attempts, attempts >= properties.maxAttempts()
                    ? ChallengeRepository.Status.LOCKED : ChallengeRepository.Status.PENDING, null);
            return null;
        }));
        if (verified == null) {
            throw new BusinessException(ErrorCode.INVALID_SIGN_IN_CODE, LocalizedMessage.of(
                    "Code incorrect ou plus valable : vérifiez-le ou demandez un nouveau code.",
                    "Wrong or no longer valid code: check it or ask for a new code."));
        }
        return verified.orElseThrow(() -> new BusinessException(ErrorCode.SIGN_IN_CODE_EXPIRED, LocalizedMessage.of(
                "Ce code a expiré : demandez un nouveau code.", "This code has expired: ask for a new code.")));
    }

    private void limit(String phone, String addressHash, Instant now) {
        List<Instant> recent = challenges.sentTo(phone, now.minus(HOUR));
        if (!recent.isEmpty() && recent.getLast().plus(properties.resendAfter()).isAfter(now)) {
            long seconds = seconds(recent.getLast().plus(properties.resendAfter()), now);
            throw new TooManyRequestsException(LocalizedMessage.of(
                    "Un code vient d'être envoyé à ce numéro : réessayez dans " + seconds + " s.",
                    "A code was just sent to this number: try again in " + seconds + " s."), seconds);
        }
        if (recent.size() >= properties.maxCodesPerHour()) {
            long seconds = seconds(recent.get(recent.size() - properties.maxCodesPerHour()).plus(HOUR), now);
            throw new TooManyRequestsException(LocalizedMessage.of(
                    "Trop de codes demandés pour ce numéro : réessayez dans " + minutes(seconds) + " min.",
                    "Too many codes requested for this number: try again in " + minutes(seconds) + " min."), seconds);
        }
        List<Instant> fromAddress = challenges.requestedFrom(addressHash, now.minus(HOUR));
        if (fromAddress.size() >= properties.maxRequestsPerAddressPerHour()) {
            long seconds = seconds(fromAddress.get(fromAddress.size() - properties.maxRequestsPerAddressPerHour())
                    .plus(HOUR), now);
            throw new TooManyRequestsException(LocalizedMessage.of(
                    "Trop de demandes depuis cette connexion : réessayez dans " + minutes(seconds) + " min.",
                    "Too many requests from this connection: try again in " + minutes(seconds) + " min."), seconds);
        }
    }

    /** Arrière-plan : cherche le client du numéro et lui envoie le code ; rien pour un numéro inconnu. */
    private void deliver(UUID tenant, UUID challengeId, String phone, String code) {
        try {
            TenantContext.callAs(tenant, () -> tx.execute(status -> {
                List<Party> owners = parties.byPrimaryPhone(phone);
                if (owners.isEmpty()) {
                    challenges.known(challengeId, false, null);
                    return null;
                }
                Party party = owners.getFirst();
                Map<String, String> params = Map.of("brand", branding.current().displayName(), "code", code,
                        "minutes", String.valueOf(properties.codeValidity().toMinutes()));
                MessageChannel sent = null;
                for (MessageChannel channel : channels(party, phone)) {
                    try {
                        messages.send(new TemplatedMessage(TEMPLATE, party.preferredLanguage(), params, channel, phone,
                                PURPOSE, challengeId, party.id()));
                        sent = channel;
                        break;
                    } catch (BusinessException unavailable) {
                        if (unavailable.code() != ErrorCode.MESSAGING_UNAVAILABLE) {
                            throw unavailable;
                        }
                    }
                }
                if (sent == null) {
                    LOG.warn("Aucun canal disponible pour le code de connexion du défi {}", challengeId);
                }
                challenges.known(challengeId, true, sent);
                return null;
            }));
        } catch (RuntimeException failure) {
            LOG.warn("Code de connexion du défi {} non envoyé : {}", challengeId, failure.toString());
        } finally {
            try {
                TenantContext.callAs(tenant, () -> tx.execute(status -> {
                    challenges.resolved(challengeId, now());
                    return null;
                }));
            } catch (RuntimeException failure) {
                LOG.warn("Défi {} non marqué comme traité : {}", challengeId, failure.toString());
            }
        }
    }

    /**
     * Canaux du code, toujours vers le numéro vérifié : WhatsApp d'abord si c'est le canal préféré du client et que ce
     * numéro a WhatsApp, puis le SMS ; WhatsApp en repli seulement pour un numéro qui l'a.
     */
    static List<MessageChannel> channels(Party party, String phone) {
        boolean whatsapp = party.contacts().stream().anyMatch(contact ->
                contact.kind() == ContactKind.PHONE && phone.equals(contact.value()) && contact.whatsapp());
        if (!whatsapp) {
            return List.of(MessageChannel.SMS);
        }
        return party.preferredChannel() == MessageChannel.WHATSAPP
                ? List.of(MessageChannel.WHATSAPP, MessageChannel.SMS)
                : List.of(MessageChannel.SMS, MessageChannel.WHATSAPP);
    }

    private static BusinessException unreadable() {
        LocalizedMessage message = LocalizedMessage.of(
                "Saisissez un numéro de téléphone, par exemple 621 00 00 00 ou +224 621 00 00 00.",
                "Enter a phone number, for example 621 00 00 00 or +224 621 00 00 00.");
        return new BusinessException(ErrorCode.VALIDATION_FAILED, message,
                List.of(new FieldViolation("/phone", "INVALID_VALUE", message)), List.of());
    }

    private static long seconds(Instant until, Instant now) {
        return Math.max(1, (Duration.between(now, until).toMillis() + 999) / 1000);
    }

    private static long minutes(long seconds) {
        return Math.max(1, (seconds + 59) / 60);
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
