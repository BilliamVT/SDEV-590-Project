package com.housework.api.task;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.household.Household;
import com.housework.api.household.HouseholdService;
import com.housework.api.household.InvalidAssigneeException;
import com.housework.api.schedule.OccurrenceRepository;
import com.housework.api.schedule.NotStartableException;
import com.housework.api.schedule.OccurrenceStatus;
import com.housework.api.task.BacklogDtos.CreateItemRequest;
import com.housework.api.task.BacklogDtos.ItemResponse;

/**
 * One-off items, like hanging shelves (BILLIAMVT-23). An item is a task without a rule. It stays
 * in the backlog until it's put on a day, scheduled or done; from then on it's an ordinary
 * occurrence in the week view. Skipping or deleting that day puts it back in the backlog;
 * deleting the item removes it and its days for good.
 * Always the logged-in user's household (decision record 0005). Logs by ID only.
 */
@Service
public class BacklogService {

	private static final Logger log = LoggerFactory.getLogger(BacklogService.class);

	/** The same limit as viewing the schedule, so a scheduled item can always be found. */
	private static final int MAX_YEARS_AHEAD = 2;

	private final TaskRepository tasks;

	private final OccurrenceRepository occurrences;

	private final HouseholdService households;

	private final Clock clock;

	BacklogService(TaskRepository tasks, OccurrenceRepository occurrences, HouseholdService households, Clock clock) {
		this.tasks = tasks;
		this.occurrences = occurrences;
		this.households = households;
		this.clock = clock;
	}

	/** Items not on the schedule, in the order they were added. */
	@Transactional(readOnly = true)
	public List<ItemResponse> list(long userId) {
		Household household = households.householdOf(userId);
		return tasks.findOpenItems(household.getId()).stream().map(ItemResponse::from).toList();
	}

	/**
	 * Adds an item to the backlog, or with a date straight onto that day (BILLIAMVT-59). Both happen
	 * in one transaction, so a refused date creates nothing.
	 */
	@Transactional
	public ItemResponse create(long userId, CreateItemRequest request) {
		Household household = households.householdOf(userId);
		if (request.date() != null) {
			checkScheduleDate(household, request.date());
		}
		List<Long> assignees = households.members(household.getId(), request.assignees());
		Task item = new Task(household.getId(), request.name().strip(), null, null, request.estimatedMinutes());
		item.assignTo(assignees);
		item.setColor(request.color());
		item = tasks.save(item);
		if (request.date() != null) {
			occurrences.place(item.getId(), request.date(), OccurrenceStatus.PENDING.name(), null, null);
			log.info("User {} added one-time task {} on a day in household {}", userId, item.getId(), household.getId());
		} else {
			log.info("User {} added backlog item {} in household {}", userId, item.getId(), household.getId());
		}
		return ItemResponse.from(item);
	}

	/** Puts an open item on a day from today on; it leaves the backlog. */
	@Transactional
	public void schedule(long userId, long itemId, LocalDate date) {
		Household household = households.householdOf(userId);
		Task item = openItem(household, itemId);
		checkScheduleDate(household, date);
		occurrences.place(item.getId(), date, OccurrenceStatus.PENDING.name(), null, null);
		log.info("User {} scheduled backlog item {}", userId, item.getId());
	}

	/**
	 * Sets who an open item is for, or Anyone with none (BILLIAMVT-64, several since BILLIAMVT-77); once it's put on a day, the
	 * day follows it. An item already on the schedule is assigned from the week view instead (404).
	 */
	@Transactional
	public ItemResponse assign(long userId, long itemId, Collection<Long> assigneeIds) {
		Household household = households.householdOf(userId);
		Task item = openItem(household, itemId);
		List<Long> ids = households.members(household.getId(), assigneeIds);
		item.assignTo(ids);
		log.info("User {} assigned backlog item {} to {}", userId, item.getId(),
				ids.isEmpty() ? "anyone" : "users " + ids);
		return ItemResponse.from(item);
	}

	/**
	 * Marks an open item in progress by the caller (BILLIAMVT-78); it stays started when it's put on
	 * a day. Starting it again is fine; someone else's start isn't replaced (409).
	 */
	@Transactional
	public ItemResponse start(long userId, long itemId) {
		Household household = households.householdOf(userId);
		Task item = openItem(household, itemId);
		if (item.getStartedBy() != null && item.getStartedBy() != userId) {
			throw new NotStartableException("Someone else already started this.");
		}
		item.start(userId, Instant.now(clock));
		log.info("User {} started backlog item {}", userId, item.getId());
		return ItemResponse.from(item);
	}

	/** Not in progress any more, whoever started it (BILLIAMVT-78; also Undo for {@link #start}). */
	@Transactional
	public ItemResponse stop(long userId, long itemId) {
		Household household = households.householdOf(userId);
		Task item = openItem(household, itemId);
		item.stop();
		log.info("User {} stopped backlog item {}", userId, item.getId());
		return ItemResponse.from(item);
	}

	/** A day an item can be put on: today (the household's) up to 2 years ahead. */
	private void checkScheduleDate(Household household, LocalDate date) {
		LocalDate today = today(household);
		if (date.isBefore(today)) {
			throw new InvalidScheduleException("Choose a day from today on.");
		}
		if (date.isAfter(today.plusYears(MAX_YEARS_AHEAD))) {
			throw new InvalidScheduleException("Choose a day within 2 years of today.");
		}
	}

	/** Marks an open item done on today or an earlier day; it then shows in the week view as done. */
	@Transactional
	public void done(long userId, long itemId, LocalDate date) {
		done(userId, itemId, date, null);
	}

	/**
	 * As above; {@code doneBy} is everyone who did it (BILLIAMVT-75, several since BILLIAMVT-77), or
	 * null for the caller. Each gets credit; the caller is still who marked it.
	 */
	@Transactional
	public void done(long userId, long itemId, LocalDate date, Collection<Long> doneBy) {
		Household household = households.householdOf(userId);
		List<Long> by = households.members(household.getId(), doneBy == null ? List.of(userId) : doneBy);
		if (by.isEmpty()) {
			throw new InvalidAssigneeException();
		}
		Task item = openItem(household, itemId);
		if (date.isAfter(today(household))) {
			throw new InvalidScheduleException("Choose today or an earlier day.");
		}
		occurrences.place(item.getId(), date, OccurrenceStatus.DONE.name(), userId, Instant.now(clock));
		for (long member : by) {
			occurrences.creditDone(item.getId(), date, member);
		}
		log.info("User {} marked backlog item {} done", userId, item.getId());
	}

	/**
	 * Deletes an item for good, with all its days (the database cascades to its occurrences).
	 * Unlike a recurring task there's no repeating history to keep, and an item already on a day
	 * can be deleted from the week view too.
	 */
	@Transactional
	public void delete(long userId, long itemId) {
		Household household = households.householdOf(userId);
		Task item = tasks.lockItem(household.getId(), itemId).orElseThrow(TaskNotFoundException::new);
		tasks.delete(item);
		log.info("User {} deleted backlog item {}", userId, item.getId());
	}

	/**
	 * An item still on the backlog, locked; one already on the schedule is changed from the week
	 * view instead (404 here). Locked first, then checked, so an item scheduled or marked done by
	 * someone else at the same moment isn't put on a second day (decision record 0007).
	 */
	private Task openItem(Household household, long itemId) {
		Task item = tasks.lockItem(household.getId(), itemId).orElseThrow(TaskNotFoundException::new);
		if (!tasks.isOpenItem(item.getId())) {
			throw new TaskNotFoundException();
		}
		return item;
	}

	private LocalDate today(Household household) {
		return LocalDate.now(clock.withZone(ZoneId.of(household.getTimeZone())));
	}

}
