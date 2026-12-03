package com.housework.api.schedule;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import com.housework.api.household.HouseholdDtos.MemberResponse;
import com.housework.api.task.TaskColor;

/** Response bodies for /api/schedule. */
public final class ScheduleDtos {

	private ScheduleDtos() {
	}

	/** One row of the schedule query (OccurrenceRepository.findSchedule). */
	public record ScheduledOccurrence(Long id, Long taskId, String taskName, LocalDate date, LocalDate originalDate,
			OccurrenceStatus status, Integer estimatedMinutes, boolean taskDeleted, Long completedById,
			String completedByName, Instant completedAt, boolean oneOff, boolean assignmentSet, TaskColor color,
			boolean afterDone, Long startedById, String startedByName) {
	}

	/**
	 * {@code overdue}: still pending on a day before the household's today, and its task wasn't
	 * deleted (a deleted task's missed occurrences are history, not to-dos). {@code oneOff}: a
	 * backlog item's day, which can go back to the backlog when deleted (BILLIAMVT-23).
	 * {@code completedById}: who marked it done or skipped, so the front end can tell "you" from
	 * another member with the same name; null while pending or if that account was deleted
	 * (BILLIAMVT-55). {@code doneBy}: everyone who did a done day, by name, each getting credit
	 * (BILLIAMVT-75, 77); empty otherwise. {@code assignees}: who it's assigned to, the day's own
	 * or else the task's, by name; empty for Anyone (BILLIAMVT-64, 77). {@code assignmentSet}: the
	 * day has its own assignees (Anyone included) rather than following its task's, so Undo can put
	 * it back. {@code color}: the task's color, or null (BILLIAMVT-65). {@code afterDone}: the task
	 * counts from when it's done, so marking this day done (or undoing it) reschedules its later
	 * days (BILLIAMVT-63). {@code startedById}/{@code startedByName}: who has it in progress
	 * (BILLIAMVT-78); null if nobody, and always null once it's done or skipped.
	 */
	public record OccurrenceResponse(Long id, Long taskId, String taskName, LocalDate date, LocalDate originalDate,
			OccurrenceStatus status, Integer estimatedMinutes, boolean overdue, boolean taskDeleted,
			Long completedById, String completedByName, Instant completedAt, List<MemberResponse> doneBy,
			boolean oneOff, List<MemberResponse> assignees, boolean assignmentSet, TaskColor color,
			boolean afterDone, Long startedById, String startedByName) {

		static OccurrenceResponse from(ScheduledOccurrence row, LocalDate today, List<MemberResponse> doneBy,
				List<MemberResponse> assignees) {
			boolean overdue = !row.taskDeleted() && row.status() == OccurrenceStatus.PENDING
					&& row.date().isBefore(today);
			// Only a pending day is in progress; done or skipped keeps who started it, for Undo
			boolean started = row.status() == OccurrenceStatus.PENDING && !row.taskDeleted();
			return new OccurrenceResponse(row.id(), row.taskId(), row.taskName(), row.date(), row.originalDate(),
					row.status(), row.estimatedMinutes(), overdue, row.taskDeleted(), row.completedById(),
					row.completedByName(), row.completedAt(), doneBy, row.oneOff(), assignees, row.assignmentSet(),
					row.color(), row.afterDone(), started ? row.startedById() : null,
					started ? row.startedByName() : null);
		}

	}

	/** PUT /api/occurrences/{id}/status: DONE, SKIPPED, or PENDING to undo (BILLIAMVT-25). */
	public record StatusRequest(@NotNull OccurrenceStatus status,
			/** With DONE: everyone who did it, if not just the caller (BILLIAMVT-77) */
			List<Long> doneByIds,
			/** With DONE: the one member who did it (BILLIAMVT-75); used when doneByIds is absent */
			Long doneById) {

		/** Who did it, as asked; null means the caller. */
		public List<Long> doneBy() {
			return doneByIds != null ? doneByIds : doneById != null ? List.of(doneById) : null;
		}

	}

	/** PUT /api/occurrences/{id}/date: the day to move it to (BILLIAMVT-27). */
	public record MoveRequest(@NotNull LocalDate date) {
	}

	/**
	 * POST /api/occurrences/roll-forward: the overdue days the week view shows, to move to today
	 * (BILLIAMVT-62).
	 */
	public record RollForwardRequest(@NotEmpty List<Long> ids) {
	}

	/** What rolling forward did: days moved to today, and days skipped so a task isn't doubled up. */
	public record RollForwardResponse(List<OccurrenceResponse> moved, List<OccurrenceResponse> skipped) {
	}

	/** One moved day and the date it came from, for Undo. */
	public record MovedDay(@NotNull Long id, @NotNull LocalDate date) {
	}

	/** POST /api/occurrences/roll-forward/undo: puts a roll forward back as it was. */
	public record UndoRollForwardRequest(@NotNull @Valid List<MovedDay> moved, @NotNull List<Long> skipped) {
	}

	/**
	 * PUT /api/occurrences/{id}/assignee: household members, or none for Anyone (BILLIAMVT-64, 77).
	 * {@code assigneeId} is the one-member form, used when {@code assigneeIds} is absent.
	 */
	public record AssignRequest(List<Long> assigneeIds, Long assigneeId) {

		public List<Long> assignees() {
			return assigneeIds != null ? assigneeIds : assigneeId != null ? List.of(assigneeId) : List.of();
		}

	}

	/**
	 * {@code today} is the household's (its time zone), so the front end marks the same day;
	 * {@code lastViewableDate} is how far ahead the schedule can be viewed.
	 */
	public record ScheduleResponse(LocalDate from, LocalDate to, LocalDate today, LocalDate lastViewableDate,
			List<OccurrenceResponse> occurrences) {
	}

}
