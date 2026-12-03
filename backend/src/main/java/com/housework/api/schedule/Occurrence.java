package com.housework.api.schedule;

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
 * One scheduled instance of a task. Maps the occurrence table (V1). Rows are inserted by
 * {@link ScheduleGenerator}; completing (BILLIAMVT-25) and moving (BILLIAMVT-27) change them.
 */
@Entity
public class Occurrence {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	private Long taskId;

	/** The date the rule produced; unique per task, so generation never duplicates. */
	private LocalDate originalDate;

	/** Where it is on the schedule; differs from originalDate once moved. */
	private LocalDate scheduledDate;

	@Enumerated(EnumType.STRING)
	private OccurrenceStatus status;

	/** Who marked it done or skipped (the columns cover skips too), and when; cleared on undo. */
	private Long completedBy;

	private Instant completedAt;

	/** Everyone who did a done day, each getting credit (BILLIAMVT-75, 77; V9); empty otherwise. */
	@ElementCollection
	@CollectionTable(name = "occurrence_done_by", joinColumns = @JoinColumn(name = "occurrence_id"))
	@Column(name = "user_id")
	private Set<Long> doneBy = new HashSet<>();

	/**
	 * This day's own assignees (BILLIAMVT-64, 77), used once assignmentSet is true; none means
	 * Anyone.
	 */
	@ElementCollection
	@CollectionTable(name = "occurrence_assignee", joinColumns = @JoinColumn(name = "occurrence_id"))
	@Column(name = "user_id")
	private Set<Long> assignees = new HashSet<>();

	/** False: the day follows its task's assignee. */
	private boolean assignmentSet;

	/** Who started this day, and when (BILLIAMVT-78, V8); null if not started. Recurring tasks only. */
	private Long startedBy;

	private Instant startedAt;

	@CreationTimestamp
	private Instant createdAt;

	@UpdateTimestamp
	private Instant updatedAt;

	protected Occurrence() {
	}

	public Long getId() {
		return id;
	}

	public Long getTaskId() {
		return taskId;
	}

	public LocalDate getOriginalDate() {
		return originalDate;
	}

	public LocalDate getScheduledDate() {
		return scheduledDate;
	}

	public OccurrenceStatus getStatus() {
		return status;
	}

	/**
	 * Gives this day its own assignees, or Anyone with none (BILLIAMVT-64, 77). From then on the
	 * task's assignee doesn't apply to it, and regenerating the task keeps it (deleteReplaceable).
	 */
	void assignTo(Collection<Long> userIds) {
		assignees.clear();
		assignees.addAll(userIds);
		assignmentSet = true;
	}

	/** Back to following its task's assignee (BILLIAMVT-64, Undo). */
	void followTask() {
		assignees.clear();
		assignmentSet = false;
	}

	public Long getStartedBy() {
		return startedBy;
	}

	/** In progress (BILLIAMVT-78); regenerating the task keeps a started day (deleteReplaceable). */
	void start(long userId, Instant now) {
		startedBy = userId;
		startedAt = now;
	}

	/** Not in progress any more. */
	void stop() {
		startedBy = null;
		startedAt = null;
	}

	/** To another day (BILLIAMVT-27); back on its original date it's a normal day again. */
	void moveTo(LocalDate date) {
		scheduledDate = date;
	}

	/**
	 * Done or skipped records who marked it and when; back to pending (undo) clears them. A done day
	 * also records everyone who did it ({@code doneBy}, BILLIAMVT-77). Same status: no change.
	 */
	void changeStatus(OccurrenceStatus newStatus, long userId, Collection<Long> doneBy, Instant now) {
		if (newStatus == status) {
			return;
		}
		status = newStatus;
		completedBy = newStatus == OccurrenceStatus.PENDING ? null : userId;
		completedAt = newStatus == OccurrenceStatus.PENDING ? null : now;
		this.doneBy.clear();
		if (newStatus == OccurrenceStatus.DONE) {
			this.doneBy.addAll(doneBy);
		}
	}

	/** As above; a done day is done by the caller alone. */
	void changeStatus(OccurrenceStatus newStatus, long userId, Instant now) {
		changeStatus(newStatus, userId, Set.of(userId), now);
	}

}
