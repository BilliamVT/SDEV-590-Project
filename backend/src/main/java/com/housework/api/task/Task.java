package com.housework.api.task;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.HashSet;
import java.util.Set;

import jakarta.persistence.CollectionTable;
import jakarta.persistence.Column;
import jakarta.persistence.ElementCollection;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import org.hibernate.annotations.CreationTimestamp;
import org.hibernate.annotations.UpdateTimestamp;

/**
 * A recurring task, or a one-off backlog item when it has no rule (BILLIAMVT-23). Maps the task table (V1).
 * Its occurrences are generated from the rule (BILLIAMVT-38).
 */
@Entity
public class Task {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private Long householdId;

	private String name;

	/** RFC 5545 rule built by RecurrenceRules, e.g. FREQ=WEEKLY;BYDAY=SA. */
	private String recurrenceRule;

	/** Where the recurrence starts (DTSTART). */
	private LocalDate startsOn;

	private Integer estimatedMinutes;

	/** False while paused (BILLIAMVT-22). */
	private boolean active = true;

	/** Set when deleted (BILLIAMVT-22); deleted tasks are kept so their history stays. */
	private Instant deletedAt;

	/**
	 * Who is meant to do it (BILLIAMVT-64); several since BILLIAMVT-77 (V9), none means Anyone.
	 * Days can have their own (Occurrence).
	 */
	@ElementCollection
	@CollectionTable(name = "task_assignee", joinColumns = @JoinColumn(name = "task_id"))
	@Column(name = "user_id")
	private Set<Long> assignees = new HashSet<>();

	/** Repeats from the day it's marked done instead of a fixed calendar (BILLIAMVT-63, V7) */
	private boolean repeatAfterDone;

	/** The anchor (starts_on) from before the latest Done moved it, so that Done can be undone */
	private LocalDate anchorBeforeDone;

	/** The day whose Done moved the anchor */
	private Long anchoredBy;

	/**
	 * Who started a one-off item, and when (BILLIAMVT-78, V8); null if not started. A recurring
	 * task's days are started on their own (Occurrence).
	 */
	private Long startedBy;

	private Instant startedAt;

	/** The household's color for this task, or null for none (BILLIAMVT-65) */
	@Enumerated(EnumType.STRING)
	private TaskColor color;

	/** Occurrences exist up to this date (BILLIAMVT-38, V4); null before the first generation. */
	private LocalDate generatedThrough;

	@CreationTimestamp
	private Instant createdAt;

	@UpdateTimestamp
	private Instant updatedAt;

	protected Task() {
	}

	Task(Long householdId, String name, String recurrenceRule, LocalDate startsOn, Integer estimatedMinutes) {
		this.householdId = householdId;
		this.name = name;
		this.recurrenceRule = recurrenceRule;
		this.startsOn = startsOn;
		this.estimatedMinutes = estimatedMinutes;
	}

	public Long getId() {
		return id;
	}

	public Long getHouseholdId() {
		return householdId;
	}

	public String getName() {
		return name;
	}

	public String getRecurrenceRule() {
		return recurrenceRule;
	}

	public LocalDate getStartsOn() {
		return startsOn;
	}

	public Integer getEstimatedMinutes() {
		return estimatedMinutes;
	}

	public boolean isActive() {
		return active;
	}

	public boolean isDeleted() {
		return deletedAt != null;
	}

	/** Paused or deleted tasks get no new occurrences. */
	public boolean isScheduled() {
		return active && deletedAt == null;
	}

	public Set<Long> getAssignees() {
		return Set.copyOf(assignees);
	}

	/** The caller has checked that the member is in the task's household. */
	void assignTo(Collection<Long> userIds) {
		assignees.clear();
		assignees.addAll(userIds);
	}

	public boolean isRepeatAfterDone() {
		return repeatAfterDone;
	}

	void setRepeatAfterDone(boolean repeatAfterDone) {
		this.repeatAfterDone = repeatAfterDone;
	}

	public LocalDate getAnchorBeforeDone() {
		return anchorBeforeDone;
	}

	public Long getAnchoredBy() {
		return anchoredBy;
	}

	/** A Done moved the anchor: keeps the one from before, so undoing that Done can restore it. */
	void reanchor(String recurrenceRule, LocalDate startsOn, long byOccurrence) {
		LocalDate before = this.startsOn;
		this.recurrenceRule = recurrenceRule;
		this.startsOn = startsOn;
		this.anchorBeforeDone = before;
		this.anchoredBy = byOccurrence;
	}

	/** Undoing that Done: back on the anchor from before. */
	void restoreAnchor(String recurrenceRule, LocalDate startsOn) {
		this.recurrenceRule = recurrenceRule;
		this.startsOn = startsOn;
		this.anchorBeforeDone = null;
		this.anchoredBy = null;
	}

	public Long getStartedBy() {
		return startedBy;
	}

	/** A one-off item in progress (BILLIAMVT-78), in the backlog or on a day. */
	public void start(long userId, Instant now) {
		this.startedBy = userId;
		this.startedAt = now;
	}

	/** Not in progress any more. */
	public void stop() {
		this.startedBy = null;
		this.startedAt = null;
	}

	public TaskColor getColor() {
		return color;
	}

	void setColor(TaskColor color) {
		this.color = color;
	}

	public LocalDate getGeneratedThrough() {
		return generatedThrough;
	}

	void rename(String name, Integer estimatedMinutes) {
		this.name = name;
		this.estimatedMinutes = estimatedMinutes;
	}

	void reschedule(String recurrenceRule, LocalDate startsOn) {
		this.recurrenceRule = recurrenceRule;
		this.startsOn = startsOn;
		// A new schedule replaces any Done's anchor, so that Done can no longer put it back
		this.anchorBeforeDone = null;
		this.anchoredBy = null;
	}

	void pause() {
		this.active = false;
	}

	void resume() {
		this.active = true;
	}

	/** Soft delete: the task and its past occurrences stay, as history. */
	void delete(Instant now) {
		this.deletedAt = now;
	}

	/** Called by schedule generation only. */
	public void markGeneratedThrough(LocalDate date) {
		this.generatedThrough = date;
	}

}
