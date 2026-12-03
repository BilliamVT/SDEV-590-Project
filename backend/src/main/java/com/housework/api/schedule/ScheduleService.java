package com.housework.api.schedule;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.household.Household;
import com.housework.api.household.HouseholdService;
import com.housework.api.household.InvalidAssigneeException;
import com.housework.api.schedule.ScheduleDtos.MovedDay;
import com.housework.api.schedule.ScheduleDtos.OccurrenceResponse;
import com.housework.api.schedule.ScheduleDtos.RollForwardResponse;
import com.housework.api.schedule.ScheduleDtos.ScheduleResponse;
import com.housework.api.task.Task;
import com.housework.api.task.TaskAnchors;
import com.housework.api.task.TaskRepository;

/** The household's schedule for a date range, generated as needed (decision record 0005: own household only). */
@Service
public class ScheduleService {

	private static final Logger log = LoggerFactory.getLogger(ScheduleService.class);

	/** Longest range one request may ask for. */
	static final int MAX_RANGE_DAYS = 42;

	/** How far ahead the schedule can be viewed; bounds how much one request can generate. */
	static final int MAX_YEARS_AHEAD = 2;

	private final HouseholdService households;

	private final TaskRepository tasks;

	private final OccurrenceRepository occurrences;

	private final TaskAnchors anchors;

	private final ScheduleGenerator generator;

	private final Clock clock;

	private final OccurrencePeople people;

	ScheduleService(HouseholdService households, TaskRepository tasks, OccurrenceRepository occurrences,
			ScheduleGenerator generator, TaskAnchors anchors, Clock clock, OccurrencePeople people) {
		this.people = people;
		this.anchors = anchors;
		this.households = households;
		this.tasks = tasks;
		this.occurrences = occurrences;
		this.generator = generator;
		this.clock = clock;
	}

	/** Writes as well as reads: generation fills in whatever the range needs (idempotent). */
	@Transactional
	public ScheduleResponse schedule(long userId, LocalDate from, LocalDate to) {
		Household household = households.householdOf(userId);
		LocalDate today = today(household);
		LocalDate lastViewable = today.plusYears(MAX_YEARS_AHEAD);
		if (to.isBefore(from)) {
			throw new InvalidRangeException("The end date must be on or after the start date.");
		}
		if (ChronoUnit.DAYS.between(from, to) >= MAX_RANGE_DAYS) {
			throw new InvalidRangeException("View at most 6 weeks at a time.");
		}
		if (to.isAfter(lastViewable)) {
			throw new InvalidRangeException("You can view the schedule up to 2 years ahead.");
		}
		LocalDate target = generator.aheadOf(today).isAfter(to) ? generator.aheadOf(today) : to;
		// Locked, so a pause or edit at the same moment isn't overwritten (decision record 0007)
		for (Task task : tasks.lockScheduled(household.getId())) {
			generator.generateThrough(task, target);
		}
		var rows = people.respond(occurrences.findSchedule(household.getId(), from, to), today);
		return new ScheduleResponse(from, to, today, lastViewable, rows);
	}

	/**
	 * Marks an occurrence done or skipped, or back to pending (undo). Any date, and deleted tasks'
	 * occurrences too: the household decides what's true (BILLIAMVT-25).
	 */
	@Transactional
	public OccurrenceResponse changeStatus(long userId, long occurrenceId, OccurrenceStatus status) {
		return changeStatus(userId, occurrenceId, status, null);
	}

	/**
	 * As above; {@code doneBy} is everyone who did it, for when one person checks off a chore
	 * another did (BILLIAMVT-75) or several did it together (BILLIAMVT-77): each gets credit. Only
	 * for DONE; null means the caller alone. The caller is recorded as who marked it.
	 */
	@Transactional
	public OccurrenceResponse changeStatus(long userId, long occurrenceId, OccurrenceStatus status,
			Collection<Long> doneBy) {
		Household household = households.householdOf(userId);
		List<Long> by = List.of(userId);
		if (status == OccurrenceStatus.DONE) {
			by = households.members(household.getId(), doneBy == null ? by : doneBy);
			if (by.isEmpty()) {
				throw new InvalidAssigneeException();
			}
		}
		// A task that counts from when it's done (BILLIAMVT-63) is rescheduled by this, so it's locked
		// first: task, then day, the same order as an edit, so the two can't deadlock (decision 0007)
		Task afterDone = occurrences.findScheduled(household.getId(), occurrenceId)
			.flatMap(row -> tasks.findById(row.taskId()))
			.filter(Task::isRepeatAfterDone)
			.flatMap(task -> tasks.lockRecurring(household.getId(), task.getId()))
			.orElse(null);
		Occurrence occurrence = occurrences.lockInHousehold(occurrenceId, household.getId())
			.orElseThrow(OccurrenceNotFoundException::new);
		OccurrenceStatus previous = occurrence.getStatus();
		// Undoing a Done: the anchor goes back while the day is still done, so rebuilding the task's
		// pending days doesn't replace this one
		if (afterDone != null && previous == OccurrenceStatus.DONE && status != OccurrenceStatus.DONE) {
			anchors.undone(afterDone, occurrenceId, today(household));
			occurrences.flush();
		}
		occurrence.changeStatus(status, userId, by, Instant.now(clock));
		occurrences.flush();
		if (afterDone != null && previous != OccurrenceStatus.DONE && status == OccurrenceStatus.DONE) {
			anchors.done(afterDone, occurrenceId, today(household));
			occurrences.flush();
		}
		log.info("User {} changed occurrence {} from {} to {}", userId, occurrenceId, previous, status);
		return occurrences.findScheduled(household.getId(), occurrenceId)
			.map(row -> people.respond(row, today(household)))
			.orElseThrow(OccurrenceNotFoundException::new);
	}

	/**
	 * Moves one pending occurrence to another day, from the household's today up to 2 years ahead,
	 * as far as the schedule can be viewed (BILLIAMVT-27). Beyond the generated weeks is fine:
	 * generation keys on the original date, so the moved day is never duplicated. The task's rule doesn't change: its other days stay put,
	 * and editing, pausing or regenerating the task keeps the move (deleteReplaceable skips moved
	 * days). Moving it back to its original date makes it a normal day again. The same task may
	 * already be on the new day (e.g. a daily task); both show.
	 */
	@Transactional
	public OccurrenceResponse move(long userId, long occurrenceId, LocalDate date) {
		Household household = households.householdOf(userId);
		Occurrence occurrence = occurrences.lockInHousehold(occurrenceId, household.getId())
			.orElseThrow(OccurrenceNotFoundException::new);
		if (occurrence.getStatus() != OccurrenceStatus.PENDING) {
			throw new OccurrenceNotMovableException("Only a day that isn't done or skipped can be moved.");
		}
		Task task = tasks.findById(occurrence.getTaskId()).orElseThrow(OccurrenceNotFoundException::new);
		if (task.isDeleted()) {
			throw new OccurrenceNotMovableException("This task was deleted, so its days can't be moved.");
		}
		LocalDate today = today(household);
		if (date.isBefore(today)) {
			throw new InvalidMoveException("Pick today or a later day.");
		}
		if (date.isAfter(today.plusYears(MAX_YEARS_AHEAD))) {
			throw new InvalidMoveException("Pick a day up to 2 years ahead.");
		}
		LocalDate previous = occurrence.getScheduledDate();
		occurrence.moveTo(date);
		occurrences.flush();
		log.info("User {} moved occurrence {} of task {} from {} to {}", userId, occurrenceId, task.getId(), previous,
				date);
		return occurrences.findScheduled(household.getId(), occurrenceId)
			.map(row -> people.respond(row, today))
			.orElseThrow(OccurrenceNotFoundException::new);
	}

	/**
	 * Gives one pending day its own assignee, or Anyone with null (BILLIAMVT-64). The task and its
	 * other days don't change, and the day keeps this assignee if the task's assignee changes later.
	 * Done and skipped days show who did them instead, so they can't be assigned.
	 */
	@Transactional
	public OccurrenceResponse assign(long userId, long occurrenceId, Collection<Long> assigneeIds) {
		return changeAssignment(userId, occurrenceId, (household, occurrence) -> {
			List<Long> ids = households.members(household.getId(), assigneeIds);
			occurrence.assignTo(ids);
			return ids.isEmpty() ? "anyone" : "users " + ids;
		});
	}

	/**
	 * Clears a day's own assignee so it follows its task again (BILLIAMVT-64): what Undo uses when
	 * the day had no assignee of its own. Same rules as {@link #assign}.
	 */
	@Transactional
	public OccurrenceResponse followTask(long userId, long occurrenceId) {
		return changeAssignment(userId, occurrenceId, (household, occurrence) -> {
			occurrence.followTask();
			return "its task's assignee";
		});
	}

	/** Locks the day, checks it can be assigned, applies the change and returns the day. */
	private OccurrenceResponse changeAssignment(long userId, long occurrenceId,
			BiFunction<Household, Occurrence, String> change) {
		Household household = households.householdOf(userId);
		Occurrence occurrence = occurrences.lockInHousehold(occurrenceId, household.getId())
			.orElseThrow(OccurrenceNotFoundException::new);
		if (occurrence.getStatus() != OccurrenceStatus.PENDING) {
			throw new OccurrenceNotAssignableException("Only a day that isn't done or skipped can be assigned.");
		}
		Task task = tasks.findById(occurrence.getTaskId()).orElseThrow(OccurrenceNotFoundException::new);
		if (task.isDeleted()) {
			throw new OccurrenceNotAssignableException("This task was deleted, so its days can't be assigned.");
		}
		String who = change.apply(household, occurrence);
		occurrences.flush();
		log.info("User {} assigned occurrence {} of task {} to {}", userId, occurrenceId, task.getId(), who);
		return occurrences.findScheduled(household.getId(), occurrenceId)
			.map(row -> people.respond(row, today(household)))
			.orElseThrow(OccurrenceNotFoundException::new);
	}

	/**
	 * Marks a pending day in progress by the caller (BILLIAMVT-78). A one-off item's day is started
	 * on its task, so it stays started in the backlog too; its task is locked first, then the day, as
	 * edits do (decision record 0007). Starting it again is fine; someone else's start isn't
	 * replaced (409), and nor is a done or skipped day or a deleted task's.
	 */
	@Transactional
	public OccurrenceResponse start(long userId, long occurrenceId) {
		return changeProgress(userId, occurrenceId, true);
	}

	/** Not in progress any more (BILLIAMVT-78), whoever started it: also Undo for {@link #start}. */
	@Transactional
	public OccurrenceResponse stop(long userId, long occurrenceId) {
		return changeProgress(userId, occurrenceId, false);
	}

	private OccurrenceResponse changeProgress(long userId, long occurrenceId, boolean start) {
		Household household = households.householdOf(userId);
		Task item = occurrences.findScheduled(household.getId(), occurrenceId)
			.filter(row -> row.oneOff())
			.flatMap(row -> tasks.lockItem(household.getId(), row.taskId()))
			.orElse(null);
		Occurrence occurrence = occurrences.lockInHousehold(occurrenceId, household.getId())
			.orElseThrow(OccurrenceNotFoundException::new);
		Task task = item != null ? item
				: tasks.findById(occurrence.getTaskId()).orElseThrow(OccurrenceNotFoundException::new);
		if (start) {
			if (occurrence.getStatus() != OccurrenceStatus.PENDING || task.isDeleted()) {
				throw new NotStartableException("Only a day that isn't done or skipped can be started.");
			}
			Long startedBy = item != null ? item.getStartedBy() : occurrence.getStartedBy();
			if (startedBy != null && startedBy != userId) {
				throw new NotStartableException("Someone else already started this.");
			}
			Instant now = Instant.now(clock);
			if (item != null) {
				item.start(userId, now);
			}
			else {
				occurrence.start(userId, now);
			}
		}
		else if (item != null) {
			item.stop();
		}
		else {
			occurrence.stop();
		}
		occurrences.flush();
		log.info("User {} {} occurrence {} of task {}", userId, start ? "started" : "stopped", occurrenceId,
				task.getId());
		return occurrences.findScheduled(household.getId(), occurrenceId)
			.map(row -> people.respond(row, today(household)))
			.orElseThrow(OccurrenceNotFoundException::new);
	}

	/**
	 * Moves the given overdue days to today (BILLIAMVT-62), as the week view's "Move to today".
	 * A task gets at most one pending day today: if it already has one, its overdue days are
	 * skipped; otherwise its latest overdue day moves and any older ones are skipped. All the days
	 * are locked first (in id order, so two requests can't deadlock), and if any is no longer a
	 * pending overdue day of a task that still exists, nothing changes (409; decision record 0007).
	 */
	@Transactional
	public RollForwardResponse rollForward(long userId, List<Long> ids) {
		Household household = households.householdOf(userId);
		LocalDate today = today(household);
		List<Occurrence> days = lockAll(household, ids);
		for (Occurrence day : days) {
			if (day.getStatus() != OccurrenceStatus.PENDING || !day.getScheduledDate().isBefore(today)
					|| taskDeleted(day)) {
				throw new OccurrenceNotMovableException("Some of these days have changed.");
			}
		}
		Instant now = Instant.now(clock);
		List<Long> moved = new ArrayList<>();
		List<Long> skipped = new ArrayList<>();
		Map<Long, List<Occurrence>> byTask = days.stream()
			.collect(Collectors.groupingBy(Occurrence::getTaskId, LinkedHashMap::new, Collectors.toList()));
		for (List<Occurrence> taskDays : byTask.values()) {
			taskDays.sort(Comparator.comparing(Occurrence::getScheduledDate).reversed());
			Long taskId = taskDays.getFirst().getTaskId();
			boolean hasToday = occurrences.existsByTaskIdAndScheduledDateAndStatus(taskId, today,
					OccurrenceStatus.PENDING);
			for (int i = 0; i < taskDays.size(); i++) {
				Occurrence day = taskDays.get(i);
				if (i == 0 && !hasToday) {
					day.moveTo(today);
					moved.add(day.getId());
				}
				else {
					day.changeStatus(OccurrenceStatus.SKIPPED, userId, now);
					skipped.add(day.getId());
				}
			}
		}
		occurrences.flush();
		log.info("User {} rolled overdue days forward to {}: moved {}, skipped {}", userId, today, moved, skipped);
		return new RollForwardResponse(rows(household, today, moved), rows(household, today, skipped));
	}

	/**
	 * Undo for a roll forward: moved days go back to their dates, skipped days are pending again.
	 * Only a moved day still pending on today, back to an earlier date, and only a day still
	 * skipped; otherwise nothing changes (409). This is the one way a day can be moved into the
	 * past, so it's limited to putting a roll forward back.
	 */
	@Transactional
	public RollForwardResponse undoRollForward(long userId, List<MovedDay> moved, List<Long> skipped) {
		Household household = households.householdOf(userId);
		LocalDate today = today(household);
		List<Long> ids = new ArrayList<>(moved.stream().map(MovedDay::id).toList());
		ids.addAll(skipped);
		Map<Long, Occurrence> days = lockAll(household, ids).stream()
			.collect(Collectors.toMap(Occurrence::getId, day -> day));
		for (MovedDay back : moved) {
			Occurrence day = days.get(back.id());
			if (day.getStatus() != OccurrenceStatus.PENDING || !day.getScheduledDate().equals(today)
					|| !back.date().isBefore(today) || back.date().isBefore(today.minusYears(MAX_YEARS_AHEAD))) {
				throw new OccurrenceNotMovableException("Some of these days have changed.");
			}
		}
		for (Long id : skipped) {
			if (days.get(id).getStatus() != OccurrenceStatus.SKIPPED) {
				throw new OccurrenceNotMovableException("Some of these days have changed.");
			}
		}
		Instant now = Instant.now(clock);
		moved.forEach(back -> days.get(back.id()).moveTo(back.date()));
		skipped.forEach(id -> days.get(id).changeStatus(OccurrenceStatus.PENDING, userId, now));
		occurrences.flush();
		log.info("User {} undid rolling forward: moved back {}, unskipped {}", userId,
				moved.stream().map(MovedDay::id).toList(), skipped);
		return new RollForwardResponse(rows(household, today, moved.stream().map(MovedDay::id).toList()),
				rows(household, today, skipped));
	}

	/** Locks the days in id order; 404 if any isn't one of the household's. */
	private List<Occurrence> lockAll(Household household, List<Long> ids) {
		List<Occurrence> locked = new ArrayList<>();
		for (Long id : ids.stream().distinct().sorted().toList()) {
			locked.add(occurrences.lockInHousehold(id, household.getId()).orElseThrow(OccurrenceNotFoundException::new));
		}
		return locked;
	}

	private boolean taskDeleted(Occurrence day) {
		return tasks.findById(day.getTaskId()).map(Task::isDeleted).orElse(true);
	}

	private List<OccurrenceResponse> rows(Household household, LocalDate today, List<Long> ids) {
		return ids.stream()
			.map(id -> occurrences.findScheduled(household.getId(), id)
				.map(row -> people.respond(row, today))
				.orElseThrow(OccurrenceNotFoundException::new))
			.toList();
	}

	/**
	 * Deletes one occurrence for good, whatever its status or task (BILLIAMVT-25). Nothing records
	 * the deletion, so editing a still-active task's schedule may regenerate an upcoming day.
	 */
	@Transactional
	public void deleteOccurrence(long userId, long occurrenceId) {
		Household household = households.householdOf(userId);
		Occurrence occurrence = occurrences.lockInHousehold(occurrenceId, household.getId())
			.orElseThrow(OccurrenceNotFoundException::new);
		occurrences.delete(occurrence);
		log.info("User {} deleted occurrence {} of task {}", userId, occurrenceId, occurrence.getTaskId());
	}

	private LocalDate today(Household household) {
		return LocalDate.now(clock.withZone(ZoneId.of(household.getTimeZone())));
	}

}
