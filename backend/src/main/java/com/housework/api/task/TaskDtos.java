package com.housework.api.task;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies for /api/tasks. */
public final class TaskDtos {

	private TaskDtos() {
	}

	/**
	 * The schedule comes as menu fields, never rule text (decision record 0003). Which fields are
	 * needed depends on the frequency; RecurrenceRules checks them.
	 */
	/** Also the body for editing (PUT /api/tasks/{id}). */
	public record CreateTaskRequest(
			@NotBlank @Size(max = 100) String name,
			@NotNull Frequency frequency,
			/** EVERY_N_DAYS, EVERY_N_WEEKS and EVERY_N_MONTHS */
			Integer interval,
			/** WEEKLY and EVERY_N_WEEKS: one or more days (BILLIAMVT-50) */
			List<DayOfWeek> daysOfWeek,
			/** MONTHLY: 1–28, or -1 for the last day */
			Integer dayOfMonth,
			/**
			 * EVERY_N_DAYS, EVERY_N_WEEKS, EVERY_N_MONTHS, YEARLY (and QUARTERLY); defaults to today in the
			 * household's time zone
			 */
			LocalDate startsOn,
			/** Optional; up to a full day */
			@Min(1) @Max(1440) Integer estimatedMinutes,
			/** Before BILLIAMVT-77: one member, or null for Anyone (BILLIAMVT-64); used if assigneeIds is null */
			Long assigneeId,
			/** Optional; null for none (BILLIAMVT-65) */
			TaskColor color,
			/**
			 * Count from when it's done (BILLIAMVT-63): only for every few days, weeks or months; null
			 * or false for a fixed schedule
			 */
			Boolean afterDone,
			/** Household members (BILLIAMVT-77); empty for Anyone */
			List<Long> assigneeIds) {

		/** Who it's assigned to, from either field; empty for Anyone. */
		public List<Long> assignees() {
			if (assigneeIds != null) {
				return assigneeIds;
			}
			return assigneeId == null ? List.of() : List.of(assigneeId);
		}

	}

	/** Includes the menu fields the rule was built from, so the edit form can be filled in. */
	public record TaskResponse(Long id, String name, String recurrenceRule, String schedule, Frequency frequency,
			Integer interval, List<DayOfWeek> daysOfWeek, Integer dayOfMonth, LocalDate startsOn, Integer estimatedMinutes,
			boolean active, LastDone lastDone, List<Long> assigneeIds, TaskColor color, boolean afterDone) {

		/** {@code lastDone} is null if the task has never been done. */
		static TaskResponse from(Task task, LastDone lastDone) {
			RecurrenceRules.MenuChoice choice = RecurrenceRules.parse(task.getRecurrenceRule());
			String schedule = RecurrenceRules.describe(task.getRecurrenceRule())
					+ (task.isRepeatAfterDone() ? " after it's done" : "");
			return new TaskResponse(task.getId(), task.getName(), task.getRecurrenceRule(), schedule,
					choice.frequency(), choice.interval(),
					choice.daysOfWeek(), choice.dayOfMonth(), task.getStartsOn(), task.getEstimatedMinutes(),
					task.isActive(), lastDone, task.getAssignees().stream().sorted().toList(), task.getColor(), task.isRepeatAfterDone());
		}

	}

	/**
	 * The latest day the task was done, and by whom (BILLIAMVT-26), by display name; everyone who
	 * did it since BILLIAMVT-77. Empty when they have all since deleted their accounts.
	 */
	public record LastDone(LocalDate date, List<String> byNames) {
	}

}
