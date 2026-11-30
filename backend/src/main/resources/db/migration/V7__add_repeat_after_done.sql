-- "Count from when it's done" (BILLIAMVT-63): a task that repeats from the day it's marked done
-- instead of a fixed calendar. Off for every existing task.
--
-- When a day of such a task is marked done, the task's anchor (starts_on, and the rule for every few
-- months) moves to the next due date. anchor_before_done keeps the anchor from before, and
-- anchored_by the day whose Done moved it, so undoing that Done can put the anchor back. Only the
-- latest Done can be undone this way; an older one has already been overtaken.
alter table task
    add column repeat_after_done  boolean not null default false,
    add column anchor_before_done date,
    add column anchored_by        bigint references occurrence (id) on delete set null;
