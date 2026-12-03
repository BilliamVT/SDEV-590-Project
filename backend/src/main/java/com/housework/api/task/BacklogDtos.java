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
			/** Household members (BILLIAMVT-64, 77); empty or left out for Anyone */
			List<Long> assigneeIds,
			/** Optional; null for none (BILLIAMVT-65) */
			TaskColor color) {

		public List<Long> assignees() {
			return BacklogDtos.assignees(assigneeIds);
		}

	}

	/** The day to schedule an item on, or the day it was done. */
	public record DayRequest(@NotNull LocalDate date,
			/** For done: everyone who did it (BILLIAMVT-75, 77); left out for the caller alone */
			List<Long> doneByIds) {
	}

	/**
	 * PUT /api/backlog/{id}/assignee: household members, empty for Anyone (BILLIAMVT-64, 77).
	 */
	public record AssignRequest(List<Long> assigneeIds) {

		public List<Long> assignees() {
			return BacklogDtos.assignees(assigneeIds);
		}

	}

	/** Empty, or left out, for Anyone. */
	static List<Long> assignees(List<Long> assigneeIds) {
		return assigneeIds == null ? List.of() : assigneeIds;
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
