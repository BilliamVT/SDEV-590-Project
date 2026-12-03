-- More than one person on a task (BILLIAMVT-77): a task or a day can be assigned to several
-- members, and a day can be done by several, each getting credit.
--
-- task_assignee: the whole task's assignees; none means Anyone.
-- occurrence_assignee: a day's own assignees, used once occurrence.assignment_set is true (V5);
--   none then means Anyone for that day. Days that were never changed follow the task.
-- occurrence_done_by: everyone who did a done day. occurrence.completed_by stays as who marked it
--   done or skipped, so a change made on another phone can still be told apart (BILLIAMVT-55).
--
-- Deleting an account removes its rows here (cascade), as completed_by and assigned_to were set
-- null; leaving a household is handled by the application.
create table task_assignee (
    task_id bigint not null references task (id) on delete cascade,
    user_id bigint not null references app_user (id) on delete cascade,
    primary key (task_id, user_id)
);

create table occurrence_assignee (
    occurrence_id bigint not null references occurrence (id) on delete cascade,
    user_id       bigint not null references app_user (id) on delete cascade,
    primary key (occurrence_id, user_id)
);

create table occurrence_done_by (
    occurrence_id bigint not null references occurrence (id) on delete cascade,
    user_id       bigint not null references app_user (id) on delete cascade,
    primary key (occurrence_id, user_id)
);

create index task_assignee_user_idx on task_assignee (user_id);
create index occurrence_assignee_user_idx on occurrence_assignee (user_id);
create index occurrence_done_by_user_idx on occurrence_done_by (user_id);

insert into task_assignee (task_id, user_id)
select id, assigned_to from task where assigned_to is not null;

insert into occurrence_assignee (occurrence_id, user_id)
select id, assigned_to from occurrence where assignment_set and assigned_to is not null;

insert into occurrence_done_by (occurrence_id, user_id)
select id, completed_by from occurrence where status = 'DONE' and completed_by is not null;

-- task.assigned_to and occurrence.assigned_to are no longer used. They're kept for now, since the
-- previous version keeps running for a minute while a deploy starts; a later migration drops them.
