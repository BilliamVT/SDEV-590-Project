package com.housework.api.task;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Request and response bodies for /api/backlog (BILLIAMVT-23). */
public final class BacklogDtos {

	private BacklogDtos() {
	}

	/**
	 * A one-off item has no schedule fields: it waits in the backlog until it's put on a day. With a
	 * date, it goes straight onto that day instead (BILLIAMVT-59), as if added and then scheduled.
	 */
	public record CreateItemRequest(@NotBlank @Size(max = 100) String name,
			/** Optional; up to a full day */
			@Min(1) @Max(1440) Integer estimatedMinutes,
			/** Optional; today (the household's) up to 2 years ahead */
			LocalDate date,
			/** Before BILLIAMVT-77: one member, or null for Anyone (BILLIAMVT-64); used if assigneeIds is null */
			Long assigneeId,
			/** Optional; null for none (BILLIAMVT-65) */
			TaskColor color,
			/** Household members (BILLIAMVT-77); empty for Anyone */
			List<Long> assigneeIds) {

		public List<Long> assignees() {
			return BacklogDtos.assignees(assigneeIds, assigneeId);
		}

	}

	/** The day to schedule an item on, or the day it was done. */
	public record DayRequest(@NotNull LocalDate date,
			/** Before BILLIAMVT-77: one member who did it, if not the caller (BILLIAMVT-75) */
			Long doneById,
			/** For done: everyone who did it (BILLIAMVT-77); null for the caller */
			List<Long> doneByIds) {

		/** Everyone who did it, or null for the caller. */
		public List<Long> doneBy() {
			if (doneByIds != null) {
				return doneByIds;
			}
			return doneById == null ? null : List.of(doneById);
		}

	}

	/**
	 * PUT /api/backlog/{id}/assignee: household members, empty for Anyone (BILLIAMVT-77); or before
	 * that one member, null for Anyone (BILLIAMVT-64).
	 */
	public record AssignRequest(List<Long> assigneeIds, Long assigneeId) {

		public List<Long> assignees() {
			return BacklogDtos.assignees(assigneeIds, assigneeId);
		}

	}

	/** The new list field if sent, else the old single one; empty for Anyone. */
	static List<Long> assignees(List<Long> assigneeIds, Long assigneeId) {
		if (assigneeIds != null) {
			return assigneeIds;
		}
		return assigneeId == null ? List.of() : List.of(assigneeId);
	}

	/**
	 * {@code color}: the item's color, or null (BILLIAMVT-65). {@code assigneeIds}: who the item is for,
	 * empty for Anyone (BILLIAMVT-77); its day follows it once scheduled (BILLIAMVT-64). {@code startedById}: who has it
	 * in progress, or null (BILLIAMVT-78); it stays started once put on a day.
	 */
	public record ItemResponse(Long id, String name, Integer estimatedMinutes, List<Long> assigneeIds, TaskColor color,
			Long startedById) {

		static ItemResponse from(Task task) {
			return new ItemResponse(task.getId(), task.getName(), task.getEstimatedMinutes(),
					task.getAssignees().stream().sorted().toList(),
					task.getColor(), task.getStartedBy());
		}

	}

}
