package com.skyrocket.core.task;

import com.skyrocket.core.common.security.Actor;
import com.skyrocket.core.common.tenancy.TenantContext;
import com.skyrocket.kernel.error.LocalizedMessage;
import java.sql.Array;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Tâches du locataire courant (RLS). */
@Repository
class TaskRepository {

    private static final String COLUMNS = "id, kind, title_fr, title_en, description, subject_type, subject_id,"
            + " subject_label, link, queue, assignee, excluded_subjects, excluded_usernames, status, outcome, comment,"
            + " created_at, created_by, due_at, completed_at, completed_by, version";

    /** Tâches à prendre par l'acteur : non attribuées, d'une de ses files, sans exclusion. */
    private static final String CLAIMABLE = "(assignee is null and queue = any(:roles)"
            + " and not (:subject = any(excluded_subjects)) and not (:username = any(excluded_usernames)))";

    /** Tâche à enregistrer. Échéance : {@code dueAt} s'il est donné, sinon maintenant plus {@code dueHours}. */
    record NewTask(
            OpenTask task, String description, String assignee, String createdBy, int dueHours, Instant dueAt) {}

    private final JdbcClient jdbc;

    TaskRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Task insert(NewTask row) {
        OpenTask task = row.task();
        String due = row.dueAt() == null ? "now() + make_interval(hours => :hours)" : "cast(:dueAt as timestamptz)";
        JdbcClient.StatementSpec statement = jdbc.sql("insert into task.task (tenant_id, kind, title_fr, title_en,"
                        + " description, subject_type, subject_id, subject_label, link, queue, assignee, excluded_subjects,"
                        + " excluded_usernames, created_by, due_at) values (:tenant, :kind, :titleFr, :titleEn, :description,"
                        + " :subjectType, :subjectId, :subjectLabel, :link, :queue, :assignee, :excludedSubjects,"
                        + " :excludedUsernames, :createdBy, " + due + ") returning " + COLUMNS)
                .param("tenant", TenantContext.require())
                .param("kind", task.kind().name())
                .param("titleFr", task.title().fr())
                .param("titleEn", task.title().en())
                .param("description", row.description())
                .param("subjectType", task.subjectType())
                .param("subjectId", task.subjectId())
                .param("subjectLabel", task.subjectLabel())
                .param("link", task.link())
                .param("queue", task.queue())
                .param("assignee", row.assignee())
                .param("excludedSubjects", array(task.excludedSubjects()))
                .param("excludedUsernames", array(task.excludedUsernames()))
                .param("createdBy", row.createdBy());
        statement = row.dueAt() == null
                ? statement.param("hours", row.dueHours())
                : statement.param("dueAt", OffsetDateTime.ofInstant(row.dueAt(), ZoneOffset.UTC));
        return statement.query(TaskRepository::task).single();
    }

    Optional<Task> find(UUID id) {
        return jdbc.sql("select " + COLUMNS + " from task.task where id = :id")
                .param("id", id)
                .query(TaskRepository::task)
                .optional();
    }

    /** Tâches attribuées à l'acteur, plus (si {@code claimable}) celles qu'il peut prendre ; par échéance. */
    List<Task> inbox(Actor actor, boolean assigned, boolean claimable, TaskStatus status) {
        String mine = status == TaskStatus.OPEN
                ? "assignee = :username"
                : "(assignee = :username or completed_by = :username)";
        String filter = assigned && claimable ? "(" + mine + " or " + CLAIMABLE + ")" : assigned ? mine : CLAIMABLE;
        return actorParams(jdbc.sql("select " + COLUMNS + " from task.task where status = :status and " + filter
                        + order(status)), actor)
                .param("status", status.name())
                .query(TaskRepository::task)
                .list();
    }

    /** Toutes les tâches du locataire dans ce statut ; par échéance. */
    List<Task> all(TaskStatus status) {
        return jdbc.sql("select " + COLUMNS + " from task.task where status = :status" + order(status))
                .param("status", status.name())
                .query(TaskRepository::task)
                .list();
    }

    /** Ouvertes pour l'acteur (attribuées ou à prendre), dont en retard, dont attribuées. */
    long[] counts(Actor actor) {
        return actorParams(jdbc.sql("select count(*), count(*) filter (where due_at < now()),"
                        + " count(*) filter (where assignee = :username)"
                        + " from task.task where status = 'OPEN' and (assignee = :username or " + CLAIMABLE + ")"), actor)
                .query((rs, row) -> new long[] {rs.getLong(1), rs.getLong(2), rs.getLong(3)})
                .single();
    }

    /** Attribue une tâche encore ouverte et libre ; vide si elle ne l'est plus. */
    Optional<Task> claim(UUID id, String username) {
        return jdbc.sql("update task.task set assignee = :username, version = version + 1"
                        + " where id = :id and status = 'OPEN' and assignee is null returning " + COLUMNS)
                .param("username", username)
                .param("id", id)
                .query(TaskRepository::task)
                .optional();
    }

    /** Remet dans sa file une tâche ouverte attribuée à {@code assignee} ; vide sinon. */
    Optional<Task> release(UUID id, String assignee) {
        return jdbc.sql("update task.task set assignee = null, version = version + 1"
                        + " where id = :id and status = 'OPEN' and assignee = :assignee and queue is not null"
                        + " returning " + COLUMNS)
                .param("assignee", assignee)
                .param("id", id)
                .query(TaskRepository::task)
                .optional();
    }

    /** Termine une tâche encore ouverte, en l'attribuant à qui la termine ; vide si elle ne l'est plus. */
    Optional<Task> complete(UUID id, long version, String by, String outcome, String comment) {
        return jdbc.sql("update task.task set status = 'COMPLETED', outcome = :outcome, comment = :comment,"
                        + " completed_at = now(), completed_by = :by, assignee = coalesce(assignee, :by),"
                        + " version = version + 1 where id = :id and status = 'OPEN' and version = :version"
                        + " returning " + COLUMNS)
                .param("outcome", outcome)
                .param("comment", comment)
                .param("by", by)
                .param("id", id)
                .param("version", version)
                .query(TaskRepository::task)
                .optional();
    }

    /** Termine les tâches ouvertes de cet objet et de ces types ; rend les tâches fermées. */
    List<Task> closeFor(String subjectType, UUID subjectId, Set<TaskKind> kinds, String outcome, String by) {
        return jdbc.sql("update task.task set status = 'COMPLETED', outcome = :outcome, completed_at = now(),"
                        + " completed_by = :by, version = version + 1 where status = 'OPEN' and subject_type = :type"
                        + " and subject_id = :subject and kind = any(:kinds) returning " + COLUMNS)
                .param("outcome", outcome)
                .param("by", by)
                .param("type", subjectType)
                .param("subject", subjectId)
                .param("kinds", kinds.stream().map(Enum::name).toArray(String[]::new))
                .query(TaskRepository::task)
                .list();
    }

    private static String order(TaskStatus status) {
        return status == TaskStatus.OPEN ? " order by due_at, created_at, id" : " order by completed_at desc, id desc";
    }

    private static JdbcClient.StatementSpec actorParams(JdbcClient.StatementSpec statement, Actor actor) {
        return statement
                .param("username", actor.username())
                .param("subject", actor.subject())
                .param("roles", array(actor.roles()));
    }

    private static String[] array(Set<String> values) {
        return values.stream().sorted().toArray(String[]::new);
    }

    private static Task task(ResultSet rs, int row) throws SQLException {
        return new Task(
                rs.getObject("id", UUID.class),
                TaskKind.valueOf(rs.getString("kind")),
                LocalizedMessage.of(rs.getString("title_fr"), rs.getString("title_en")),
                rs.getString("description"),
                rs.getString("subject_type"),
                rs.getObject("subject_id", UUID.class),
                rs.getString("subject_label"),
                rs.getString("link"),
                rs.getString("queue"),
                rs.getString("assignee"),
                strings(rs.getArray("excluded_subjects")),
                strings(rs.getArray("excluded_usernames")),
                TaskStatus.valueOf(rs.getString("status")),
                rs.getString("outcome"),
                rs.getString("comment"),
                instant(rs.getTimestamp("created_at")),
                rs.getString("created_by"),
                instant(rs.getTimestamp("due_at")),
                instant(rs.getTimestamp("completed_at")),
                rs.getString("completed_by"),
                rs.getLong("version"));
    }

    private static Set<String> strings(Array array) throws SQLException {
        return array == null ? Set.of() : Set.of((String[]) array.getArray());
    }

    private static Instant instant(Timestamp timestamp) {
        return timestamp == null ? null : timestamp.toInstant();
    }
}
