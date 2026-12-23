package com.skyrocket.core.task;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.web.CursorPage;
import com.skyrocket.core.common.web.Languages;
import com.skyrocket.core.common.web.Link;
import com.skyrocket.kernel.error.BusinessException;
import com.skyrocket.kernel.error.ErrorCode;
import com.skyrocket.kernel.error.FieldViolation;
import com.skyrocket.kernel.error.LocalizedMessage;
import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Corbeille de tâches (§9.11) : lecture par portée, compteur, prise, remise, fin et tâche libre. */
@RestController
class TaskController {

    static final String TASKS = "/api/v1/tasks";
    static final int DEFAULT_LIMIT = 50;
    static final int MAX_LIMIT = 200;

    private final TaskService service;

    TaskController(TaskService service) {
        this.service = service;
    }

    /** Fin d'une tâche libre : commentaire facultatif. */
    record CompleteTaskRequest(String comment) {}

    record Subject(String type, UUID id, String label) {}

    @JsonInclude(JsonInclude.Include.NON_NULL)
    record TaskView(
            UUID id,
            TaskKind kind,
            String title,
            String description,
            Subject subject,
            String link,
            String queue,
            String assignee,
            TaskStatus status,
            String outcome,
            String comment,
            Instant createdAt,
            String createdBy,
            Instant dueAt,
            boolean overdue,
            Instant completedAt,
            String completedBy,
            Map<String, Link> _links) {

        static TaskView of(Task task, Actor actor, String language) {
            String self = TASKS + "/" + task.id();
            Map<String, Link> links = new LinkedHashMap<>();
            links.put("self", new Link(self));
            if (TaskService.claimable(actor, task)) {
                links.put("claim", new Link(self + "/claim"));
            }
            if (releasable(actor, task)) {
                links.put("release", new Link(self + "/release"));
            }
            if (completable(actor, task)) {
                links.put("complete", new Link(self + "/complete"));
            }
            return new TaskView(
                    task.id(),
                    task.kind(),
                    task.title().in(language),
                    task.description(),
                    task.subjectType() == null ? null : new Subject(task.subjectType(), task.subjectId(), task.subjectLabel()),
                    task.link(),
                    task.queue(),
                    task.assignee(),
                    task.status(),
                    task.outcome(),
                    task.comment(),
                    task.createdAt(),
                    task.createdBy(),
                    task.dueAt(),
                    task.overdue(Instant.now()),
                    task.completedAt(),
                    task.completedBy(),
                    links);
        }

        private static boolean releasable(Actor actor, Task task) {
            return task.status() == TaskStatus.OPEN
                    && task.assignee() != null
                    && task.queue() != null
                    && (task.assignee().equals(actor.username()) || actor.has(TaskService.TENANT_ADMIN));
        }

        private static boolean completable(Actor actor, Task task) {
            if (task.status() != TaskStatus.OPEN || !task.kind().manual()) {
                return false;
            }
            return task.assignee() == null
                    ? TaskService.claimable(actor, task)
                    : task.assignee().equals(actor.username()) || actor.has(TaskService.TENANT_ADMIN);
        }
    }

    record SummaryView(long open, long overdue, long assignedToMe, Map<String, Link> _links) {}

    @GetMapping(path = TASKS, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<CursorPage<TaskView>> listTasks(
            @RequestParam(required = false) String assignee,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer limit,
            HttpServletRequest request) {
        List<FieldViolation> violations = new ArrayList<>();
        TaskService.Scope scope = scope(assignee, violations);
        TaskStatus wanted = status(status, violations);
        if (!violations.isEmpty()) {
            throw new BusinessException(
                    ErrorCode.VALIDATION_FAILED,
                    LocalizedMessage.of(
                            "La demande est invalide (" + violations.size() + " erreur(s)) : voir errors.",
                            "The request is invalid (" + violations.size() + " error(s)): see errors."),
                    List.copyOf(violations),
                    List.of());
        }
        CursorPage.Request page = CursorPage.Request.of(cursor, limit, DEFAULT_LIMIT, MAX_LIMIT);
        Actor actor = Actor.current();
        String language = Languages.resolve(request);
        List<Task> all = service.inbox(actor, scope, wanted);
        Integer after = page.afterAs(Integer::valueOf);
        int from = after == null ? 0 : Math.max(0, after);
        List<Ranked> rows = new ArrayList<>();
        for (int position = from; position < all.size() && rows.size() < page.fetchSize(); position++) {
            rows.add(new Ranked(position + 1, all.get(position)));
        }
        CursorPage<Ranked> ranked = CursorPage.of(rows, page, row -> Integer.toString(row.position()), request);
        CursorPage<TaskView> body = new CursorPage<>(
                ranked.items().stream().map(row -> TaskView.of(row.task(), actor, language)).toList(),
                ranked.nextCursor(),
                ranked._links());
        return ok(request, body);
    }

    private record Ranked(int position, Task task) {}

    @GetMapping(path = TASKS + "/summary", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<SummaryView> getTaskSummary(HttpServletRequest request) {
        TaskService.Summary summary = service.summary(Actor.current());
        Map<String, Link> links = new LinkedHashMap<>();
        links.put("self", new Link(TASKS + "/summary"));
        links.put("inbox", new Link(TASKS));
        return ok(request, new SummaryView(summary.open(), summary.overdue(), summary.assignedToMe(), links));
    }

    @GetMapping(path = TASKS + "/{id}", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TaskView> getTask(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, TaskView.of(service.find(actor, id), actor, Languages.resolve(request)));
    }

    @PostMapping(path = TASKS, consumes = MediaType.APPLICATION_JSON_VALUE, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TaskView> createTask(@RequestBody TaskService.CreateTaskRequest body, HttpServletRequest request) {
        Actor actor = Actor.current();
        Task created = service.create(actor, body);
        return ResponseEntity.created(URI.create(TASKS + "/" + created.id()))
                .header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request))
                .body(TaskView.of(created, actor, Languages.resolve(request)));
    }

    @PostMapping(path = TASKS + "/{id}/claim", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TaskView> claimTask(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, TaskView.of(service.claim(actor, id), actor, Languages.resolve(request)));
    }

    @PostMapping(path = TASKS + "/{id}/release", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TaskView> releaseTask(@PathVariable UUID id, HttpServletRequest request) {
        Actor actor = Actor.current();
        return ok(request, TaskView.of(service.release(actor, id), actor, Languages.resolve(request)));
    }

    @PostMapping(path = TASKS + "/{id}/complete", produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<TaskView> completeTask(
            @PathVariable UUID id,
            @RequestBody(required = false) CompleteTaskRequest body,
            HttpServletRequest request) {
        Actor actor = Actor.current();
        Task done = service.complete(actor, id, body == null ? null : body.comment());
        return ok(request, TaskView.of(done, actor, Languages.resolve(request)));
    }

    private static TaskService.Scope scope(String value, List<FieldViolation> violations) {
        if (value == null || value.isEmpty()) {
            return TaskService.Scope.INBOX;
        }
        return switch (value) {
            case "me" -> TaskService.Scope.ASSIGNED;
            case "claimable" -> TaskService.Scope.CLAIMABLE;
            case "all" -> TaskService.Scope.ALL;
            default -> {
                violations.add(new FieldViolation("/assignee", "UNKNOWN_VALUE", LocalizedMessage.of(
                        "Valeur inconnue : " + value + " (attendu : me, claimable ou all).",
                        "Unknown value: " + value + " (expected: me, claimable or all).")));
                yield null;
            }
        };
    }

    private static TaskStatus status(String value, List<FieldViolation> violations) {
        if (value == null || value.isEmpty()) {
            return TaskStatus.OPEN;
        }
        try {
            return TaskStatus.valueOf(value);
        } catch (IllegalArgumentException e) {
            violations.add(new FieldViolation("/status", "UNKNOWN_VALUE", LocalizedMessage.of(
                    "Valeur inconnue : " + value + " (attendu : OPEN ou COMPLETED).",
                    "Unknown value: " + value + " (expected: OPEN or COMPLETED).")));
            return null;
        }
    }

    private static <T> ResponseEntity<T> ok(HttpServletRequest request, T body) {
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_LANGUAGE, Languages.resolve(request)).body(body);
    }
}
