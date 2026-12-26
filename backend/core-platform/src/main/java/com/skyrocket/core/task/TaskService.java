package com.skyrocket.core.task;

import com.skyrocket.core.audit.AuditRecord;
import com.skyrocket.core.audit.AuditTrail;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Corbeille de tâches (§8.2, ADR-0016). Une tâche appartient à une file (un rôle) et peut être attribuée à une
 * personne. La séparation des tâches écarte certaines personnes : la corbeille ne leur montre pas la tâche et
 * refuse qu'elles la prennent. Les tâches du circuit se ferment par l'action attendue, jamais à la main.
 */
@Service
class TaskService implements Tasks {

    static final String TENANT_ADMIN = "TENANT_ADMIN";
    /** Files ouvertes aux tâches libres : les rôles métier attribuables aux utilisateurs (§3.2). */
    static final Set<String> QUEUES = Set.of(
            "PRODUCT_DESIGNER", "LEGAL_REVIEWER", "TENANT_ADMIN", "UNDERWRITER", "BROKER", "CLAIMS_HANDLER", "RISK_CARRIER");
    static final Pattern USERNAME = Pattern.compile("^[a-z0-9][a-z0-9._-]{1,62}$");
    static final int TITLE_MAX = 200;
    static final int TEXT_MAX = 2000;
    static final String DONE = "DONE";

    /** Portée d'une lecture : ma corbeille, mes tâches, celles à prendre, ou toutes (administrateur). */
    enum Scope {
        INBOX,
        ASSIGNED,
        CLAIMABLE,
        ALL
    }

    /** Compteur de la corbeille : ouvertes pour moi, dont en retard, dont attribuées à moi. */
    record Summary(long open, long overdue, long assignedToMe) {}

    /** Tâche libre : titre, description, file ou personne, échéance facultative (AAAA-MM-JJ, fin de journée UTC). */
    record CreateTaskRequest(String title, String description, String queue, String assignee, String dueDate) {}

    private final TaskRepository repository;
    private final AuditTrail audit;
    private final TaskProperties properties;
    private final Clock clock = Clock.systemUTC();

    TaskService(TaskRepository repository, AuditTrail audit, TaskProperties properties) {
        this.repository = repository;
        this.audit = audit;
        this.properties = properties;
    }

    @Override
    @Transactional
    public UUID open(OpenTask task, Actor actor) {
        Task created = repository.insert(new TaskRepository.NewTask(
                task, null, task.assignee(), actor.username(), properties.dueHours(task.kind()),
                task.due() == null ? null : clock.instant().plus(task.due())));
        record("task.created", created, actor, created(created));
        return created.id();
    }

    @Override
    @Transactional
    public void closeFor(String subjectType, UUID subjectId, Set<TaskKind> kinds, String outcome, Actor actor) {
        for (Task closed : repository.closeFor(subjectType, subjectId, kinds, outcome, actor.username())) {
            record("task.completed", closed, actor, Map.of("kind", closed.kind().name(), "outcome", outcome));
        }
    }

    @Transactional(readOnly = true)
    List<Task> inbox(Actor actor, Scope scope, TaskStatus status) {
        boolean open = status == TaskStatus.OPEN;
        return switch (scope) {
            // Une tâche terminée appartient à qui l'avait ou l'a terminée : plus rien n'est à prendre.
            case INBOX -> repository.inbox(actor, true, open, status);
            case ASSIGNED -> repository.inbox(actor, true, false, status);
            case CLAIMABLE -> open ? repository.inbox(actor, false, true, status) : List.of();
            case ALL -> {
                actor.requireAnyRole(TENANT_ADMIN);
                yield repository.all(status);
            }
        };
    }

    @Transactional(readOnly = true)
    Summary summary(Actor actor) {
        long[] counts = repository.counts(actor);
        return new Summary(counts[0], counts[1], counts[2]);
    }

    /** Tâche visible de l'acteur ; sinon 404, sans dire qu'elle existe. */
    @Transactional(readOnly = true)
    Task find(Actor actor, UUID id) {
        Task task = repository.find(id).orElseThrow(() -> notFound(id));
        if (!visible(actor, task)) {
            throw notFound(id);
        }
        return task;
    }

    @Transactional
    Task claim(Actor actor, UUID id) {
        Task task = find(actor, id);
        requireOpen(task);
        if (actor.username().equals(task.assignee())) {
            return task;
        }
        if (task.assignee() != null) {
            throw taken(task);
        }
        requireClaimable(actor, task);
        Task claimed = repository.claim(id, actor.username()).orElseThrow(() -> changed(id));
        record("task.claimed", claimed, actor, Map.of("assignee", actor.username()));
        return claimed;
    }

    @Transactional
    Task release(Actor actor, UUID id) {
        Task task = find(actor, id);
        requireOpen(task);
        if (task.assignee() == null) {
            throw conflict("Cette tâche n'est attribuée à personne.", "This task is not assigned to anyone.");
        }
        if (!actor.username().equals(task.assignee()) && !actor.has(TENANT_ADMIN)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Seul " + task.assignee() + " ou un administrateur peut rendre cette tâche.",
                    "Only " + task.assignee() + " or an administrator can release this task."));
        }
        if (task.queue() == null) {
            throw conflict(
                    "Cette tâche a été confiée directement à " + task.assignee() + " : elle n'a pas de file où revenir.",
                    "This task was given directly to " + task.assignee() + ": it has no queue to return to.");
        }
        Task released = repository.release(id, task.assignee()).orElseThrow(() -> changed(id));
        record("task.released", released, actor, Map.of("previousAssignee", task.assignee()));
        return released;
    }

    @Transactional
    Task complete(Actor actor, UUID id, String comment) {
        Task task = find(actor, id);
        requireOpen(task);
        if (!task.kind().manual()) {
            LocalizedMessage action = task.kind().closingAction();
            throw conflict(
                    "Cette tâche se ferme d'elle-même quand l'action est faite : " + action.fr() + ".",
                    "This task closes by itself once the action is done: " + action.en() + ".");
        }
        if (task.assignee() == null) {
            requireClaimable(actor, task);
        } else if (!actor.username().equals(task.assignee()) && !actor.has(TENANT_ADMIN)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Cette tâche est attribuée à " + task.assignee() + " : lui seul ou un administrateur la termine.",
                    "This task is assigned to " + task.assignee() + ": only they or an administrator can complete it."));
        }
        List<FieldViolation> violations = new ArrayList<>();
        if (comment != null && comment.length() > TEXT_MAX) {
            violations.add(tooLong("/comment", TEXT_MAX));
        }
        throwIfAny(violations);
        String stored = comment == null || comment.isBlank() ? null : comment.strip();
        Task done = repository.complete(id, task.version(), actor.username(), DONE, stored).orElseThrow(() -> changed(id));
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("kind", done.kind().name());
        details.put("outcome", DONE);
        if (stored != null) {
            details.put("comment", stored);
        }
        record("task.completed", done, actor, details);
        return done;
    }

    @Transactional
    Task create(Actor actor, CreateTaskRequest request) {
        actor.requireAnyRole(TENANT_ADMIN);
        List<FieldViolation> violations = new ArrayList<>();
        String title = request.title() == null ? null : request.title().strip();
        if (title == null || title.isEmpty()) {
            violations.add(required("/title"));
        } else if (title.length() > TITLE_MAX) {
            violations.add(tooLong("/title", TITLE_MAX));
        }
        String description = blankToNull(request.description());
        if (description != null && description.length() > TEXT_MAX) {
            violations.add(tooLong("/description", TEXT_MAX));
        }
        String queue = blankToNull(request.queue());
        String assignee = blankToNull(request.assignee());
        if (queue != null && !QUEUES.contains(queue)) {
            String allowed = String.join(", ", QUEUES.stream().sorted().toList());
            violations.add(new FieldViolation("/queue", "UNKNOWN_VALUE", LocalizedMessage.of(
                    "File inconnue : " + queue + " (attendu : " + allowed + ").",
                    "Unknown queue: " + queue + " (expected: " + allowed + ").")));
        }
        if (assignee != null && !USERNAME.matcher(assignee).matches()) {
            violations.add(new FieldViolation("/assignee", "INVALID_FORMAT", LocalizedMessage.of(
                    "Identifiant invalide : « " + assignee + " » (exemple : agent.matoto).",
                    "Invalid username: \"" + assignee + "\" (example: agent.matoto).")));
        }
        if (queue == null && assignee == null) {
            violations.add(new FieldViolation("/queue", "REQUIRED", LocalizedMessage.of(
                    "Indiquez une file ou une personne à qui confier la tâche.",
                    "Give a queue or a person to entrust the task to.")));
        }
        Instant dueAt = dueAt(violations, request.dueDate());
        throwIfAny(violations);
        OpenTask task = new OpenTask(
                TaskKind.MANUAL, LocalizedMessage.same(title), null, null, null, null, queue, assignee, Set.of(),
                Set.of());
        Task created = repository.insert(new TaskRepository.NewTask(
                task, description, assignee, actor.username(), properties.dueHours(TaskKind.MANUAL), dueAt));
        record("task.created", created, actor, created(created));
        return created;
    }

    /** Vrai si l'acteur peut voir la tâche : administrateur, titulaire, auteur, ou membre de sa file. */
    static boolean visible(Actor actor, Task task) {
        String me = actor.username();
        return actor.has(TENANT_ADMIN)
                || me.equals(task.assignee())
                || me.equals(task.completedBy())
                || me.equals(task.createdBy())
                || (task.queue() != null && actor.has(task.queue()));
    }

    /** Vrai si l'acteur peut prendre la tâche : ouverte, libre, de sa file, sans exclusion. */
    static boolean claimable(Actor actor, Task task) {
        return task.status() == TaskStatus.OPEN
                && task.assignee() == null
                && task.queue() != null
                && actor.has(task.queue())
                && !task.excludes(actor);
    }

    private static void requireClaimable(Actor actor, Task task) {
        if (task.queue() == null || !actor.has(task.queue())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, LocalizedMessage.of(
                    "Cette tâche revient à la file " + task.queue() + " : vous n'en faites pas partie.",
                    "This task belongs to the " + task.queue() + " queue: you are not part of it."));
        }
        if (task.excludes(actor)) {
            throw new BusinessException(ErrorCode.SEPARATION_OF_DUTIES, LocalizedMessage.of(
                    "Vous êtes à l'origine de l'objet de cette tâche : elle revient à une autre personne.",
                    "You are behind the subject of this task: it falls to someone else."));
        }
    }

    private static void requireOpen(Task task) {
        if (task.status() != TaskStatus.OPEN) {
            throw conflict(
                    "Cette tâche est déjà terminée" + (task.completedBy() == null ? "." : " par " + task.completedBy() + "."),
                    "This task is already completed" + (task.completedBy() == null ? "." : " by " + task.completedBy() + "."));
        }
    }

    private BusinessException changed(UUID id) {
        return repository.find(id)
                .map(current -> current.status() != TaskStatus.OPEN ? conflict(
                        "Cette tâche vient d'être terminée par " + current.completedBy() + ".",
                        "This task has just been completed by " + current.completedBy() + ".")
                        : current.assignee() != null ? taken(current)
                        : conflict("Cette tâche vient de changer : relisez-la.", "This task has just changed: read it again."))
                .orElseGet(() -> notFound(id));
    }

    private static BusinessException taken(Task task) {
        return conflict(
                "Cette tâche est déjà prise par " + task.assignee() + ".",
                "This task is already taken by " + task.assignee() + ".");
    }

    private Instant dueAt(List<FieldViolation> violations, String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.isBefore(LocalDate.now(clock))) {
                violations.add(new FieldViolation("/dueDate", "IN_THE_PAST", LocalizedMessage.of(
                        "L'échéance est aujourd'hui ou plus tard, jamais dans le passé.",
                        "The due date is today or later, never in the past.")));
                return null;
            }
            return date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant();
        } catch (DateTimeParseException e) {
            violations.add(new FieldViolation("/dueDate", "INVALID_FORMAT", LocalizedMessage.of(
                    "Date attendue au format AAAA-MM-JJ.", "Date expected as YYYY-MM-DD.")));
            return null;
        }
    }

    private static Map<String, Object> created(Task task) {
        Map<String, Object> details = new LinkedHashMap<>();
        details.put("kind", task.kind().name());
        if (task.queue() != null) {
            details.put("queue", task.queue());
        }
        if (task.assignee() != null) {
            details.put("assignee", task.assignee());
        }
        details.put("dueAt", task.dueAt().toString());
        return details;
    }

    private void record(String action, Task task, Actor actor, Map<String, Object> details) {
        audit.record(new AuditRecord(action, "TASK", task.id(), task.label(), actor, details));
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static FieldViolation required(String pointer) {
        return new FieldViolation(pointer, "REQUIRED", LocalizedMessage.of("Champ obligatoire.", "Required field."));
    }

    private static FieldViolation tooLong(String pointer, int max) {
        return new FieldViolation(pointer, "TOO_LONG",
                LocalizedMessage.of("Au plus " + max + " caractères.", "At most " + max + " characters."));
    }

    private static void throwIfAny(List<FieldViolation> violations) {
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations),
                    List.of());
        }
    }

    private static BusinessException conflict(String fr, String en) {
        return new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, LocalizedMessage.of(fr, en));
    }

    private static BusinessException notFound(UUID id) {
        return new BusinessException(ErrorCode.RESOURCE_NOT_FOUND, LocalizedMessage.of(
                "Aucune tâche " + id + " dans votre corbeille.", "No task " + id + " in your inbox."));
    }
}
