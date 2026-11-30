package com.housework.api.task;

import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.schedule.ScheduleGenerator;

/**
 * "Count from when it's done" (BILLIAMVT-63, decision record 0003): when a day of such a task is
 * marked done, the next one is due the interval after the day it was marked done, early or late. The
 * task's anchor (its start date, and for every few months its day of the month) moves there, and its
 * future pending, unmoved days are rebuilt from it, as an edit does. Undoing that Done puts the
 * anchor back. The caller holds the task's lock (decision record 0007).
 */
@Service
public class TaskAnchors {

	private static final Logger log = LoggerFactory.getLogger(TaskAnchors.class);

	/** The schedules that can count from when they're done: those with an interval. */
	static final Set<Frequency> AFTER_DONE = EnumSet.of(Frequency.EVERY_N_DAYS, Frequency.EVERY_N_WEEKS,
			Frequency.EVERY_N_MONTHS);

	private final ScheduleGenerator generator;

	TaskAnchors(ScheduleGenerator generator) {
		this.generator = generator;
	}

	/** A day was marked done on {@code doneOn} (the household's today): the next one counts from it. */
	@Transactional
	public void done(Task task, long occurrenceId, LocalDate doneOn) {
		if (!task.isRepeatAfterDone() || !task.isScheduled()) {
			return;
		}
		RecurrenceRules.MenuChoice choice = RecurrenceRules.parse(task.getRecurrenceRule());
		LocalDate next = switch (choice.frequency()) {
			case EVERY_N_DAYS -> doneOn.plusDays(choice.interval());
			// The first chosen weekday on or after the interval, as when the task was set up
			case EVERY_N_WEEKS -> choice.daysOfWeek()
				.stream()
				.map(day -> doneOn.plusWeeks(choice.interval()).with(TemporalAdjusters.nextOrSame(day)))
				.min(Comparator.naturalOrder())
				.orElseThrow();
			case EVERY_N_MONTHS -> doneOn.plusMonths(choice.interval());
			default -> throw new IllegalStateException("Not a schedule that counts from when it's done: " + task.getRecurrenceRule());
		};
		task.reanchor(rule(choice, next), next, occurrenceId);
		generator.regenerate(task, doneOn);
		log.info("Task {} counts from day {} done on {}: next on {}", task.getId(), occurrenceId, doneOn, next);
	}

	/**
	 * That Done was undone (back to pending, or changed to skipped): the task goes back on its
	 * anchor from before. Only the latest Done can be undone this way; for an older one the anchor
	 * has moved on since, and stays.
	 */
	@Transactional
	public void undone(Task task, long occurrenceId, LocalDate today) {
		if (!task.isRepeatAfterDone() || !Long.valueOf(occurrenceId).equals(task.getAnchoredBy())
				|| task.getAnchorBeforeDone() == null) {
			return;
		}
		RecurrenceRules.MenuChoice choice = RecurrenceRules.parse(task.getRecurrenceRule());
		LocalDate before = task.getAnchorBeforeDone();
		task.restoreAnchor(rule(choice, before), before);
		if (task.isScheduled()) {
			generator.regenerate(task, today);
		}
		log.info("Task {}: day {} undone, back on its anchor from {}", task.getId(), occurrenceId, before);
	}

	/** The rule from this anchor; only every few months depends on it (its day of the month). */
	private static String rule(RecurrenceRules.MenuChoice choice, LocalDate startsOn) {
		return RecurrenceRules.build(choice.frequency(), choice.interval(), choice.daysOfWeek(), choice.dayOfMonth(),
				startsOn);
	}

}
