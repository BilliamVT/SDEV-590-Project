-- "In progress" (BILLIAMVT-78): who started a job, and when. NULL means not started.
--
-- A recurring task's day is started on its own (occurrence), since the next time it's due hasn't
-- started. A one-off item is one job, so it's started on the task: that way it stays started while
-- it waits in the backlog, when it's put on a day, and if it goes back to the backlog.
--
-- Only a pending day shows as in progress. Marking it done or skipped leaves these as they are, so
-- undoing that puts it back in progress. Deleting an account clears them (set null), as
-- assigned_to does (V5); leaving a household is handled by the application.
alter table occurrence
    add column started_by bigint references app_user (id) on delete set null,
    add column started_at timestamptz;

alter table task
    add column started_by bigint references app_user (id) on delete set null,
    add column started_at timestamptz;
