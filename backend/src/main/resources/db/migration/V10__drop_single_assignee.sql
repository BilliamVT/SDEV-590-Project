-- The single-assignee columns from V5, unused since V9 (BILLIAMVT-77) moved assignees to
-- task_assignee and occurrence_assignee (BILLIAMVT-79). Dropping a column drops its index and
-- foreign key too. occurrence.assignment_set stays: it still says a day has its own assignees.
alter table task drop column assigned_to;
alter table occurrence drop column assigned_to;
