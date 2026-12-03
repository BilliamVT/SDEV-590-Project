package com.housework.api.schedule;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.housework.api.schedule.ScheduleDtos.AssignRequest;
import com.housework.api.schedule.ScheduleDtos.MoveRequest;
import com.housework.api.schedule.ScheduleDtos.OccurrenceResponse;
import com.housework.api.schedule.ScheduleDtos.RollForwardRequest;
import com.housework.api.schedule.ScheduleDtos.RollForwardResponse;
import com.housework.api.schedule.ScheduleDtos.ScheduleResponse;
import com.housework.api.schedule.ScheduleDtos.StatusRequest;
import com.housework.api.schedule.ScheduleDtos.UndoRollForwardRequest;

/** The logged-in user's household's schedule. No household IDs: see decision record 0005. */
@RestController
class ScheduleController {

	private final ScheduleService schedule;

	ScheduleController(ScheduleService schedule) {
		this.schedule = schedule;
	}

	/** e.g. /api/schedule?from=2026-11-09&to=2026-11-15 (dates inclusive, at most 6 weeks) */
	@GetMapping("/api/schedule")
	ScheduleResponse get(@AuthenticationPrincipal Jwt jwt,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
			@RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
		return schedule.schedule(Long.parseLong(jwt.getSubject()), from, to);
	}

	/** Done, skipped, or PENDING to undo; returns the updated occurrence (BILLIAMVT-25). */
	@PutMapping("/api/occurrences/{id}/status")
	OccurrenceResponse changeStatus(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@Valid @RequestBody StatusRequest request) {
		return schedule.changeStatus(Long.parseLong(jwt.getSubject()), id, request.status(), request.doneByIds());
	}

	/**
	 * Moves one occurrence to another day; returns it (BILLIAMVT-27). Used by Move in the ⋯ menu
	 * (BILLIAMVT-56) and by dragging a day (BILLIAMVT-28).
	 */
	@PutMapping("/api/occurrences/{id}/date")
	OccurrenceResponse move(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@Valid @RequestBody MoveRequest request) {
		return schedule.move(Long.parseLong(jwt.getSubject()), id, request.date());
	}

	/**
	 * Moves the given overdue days to today in one go, skipping any that would double up a task
	 * (BILLIAMVT-62). 409 if any of them is no longer an overdue pending day.
	 */
	@PostMapping("/api/occurrences/roll-forward")
	RollForwardResponse rollForward(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody RollForwardRequest request) {
		return schedule.rollForward(Long.parseLong(jwt.getSubject()), request.ids());
	}

	/** Undo for a roll forward: moved days go back, skipped ones are pending again. */
	@PostMapping("/api/occurrences/roll-forward/undo")
	RollForwardResponse undoRollForward(@AuthenticationPrincipal Jwt jwt,
			@Valid @RequestBody UndoRollForwardRequest request) {
		return schedule.undoRollForward(Long.parseLong(jwt.getSubject()), request.moved(), request.skipped());
	}

	/** Gives one day its own assignee, or Anyone; returns it (BILLIAMVT-64). */
	@PutMapping("/api/occurrences/{id}/assignee")
	OccurrenceResponse assign(@AuthenticationPrincipal Jwt jwt, @PathVariable long id,
			@RequestBody AssignRequest request) {
		return schedule.assign(Long.parseLong(jwt.getSubject()), id, request.assignees());
	}

	/** Clears one day's own assignee, so it follows its task again; returns it (BILLIAMVT-64, Undo). */
	@DeleteMapping("/api/occurrences/{id}/assignee")
	OccurrenceResponse followTask(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return schedule.followTask(Long.parseLong(jwt.getSubject()), id);
	}

	/** Marks a day in progress by the caller; returns it (BILLIAMVT-78). 409 if someone else started it. */
	@PutMapping("/api/occurrences/{id}/progress")
	OccurrenceResponse start(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return schedule.start(Long.parseLong(jwt.getSubject()), id);
	}

	/** Not in progress any more; returns it (BILLIAMVT-78, and Undo for starting). */
	@DeleteMapping("/api/occurrences/{id}/progress")
	OccurrenceResponse stop(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		return schedule.stop(Long.parseLong(jwt.getSubject()), id);
	}

	/** Deletes one occurrence for good (BILLIAMVT-25); the front end confirms first. */
	@DeleteMapping("/api/occurrences/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void delete(@AuthenticationPrincipal Jwt jwt, @PathVariable long id) {
		schedule.deleteOccurrence(Long.parseLong(jwt.getSubject()), id);
	}

}
