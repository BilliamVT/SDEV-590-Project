package com.housework.api.household;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface HouseholdRepository extends JpaRepository<Household, Long> {

	Optional<Household> findByInviteCode(String inviteCode);

	boolean existsByInviteCode(String inviteCode);

	/** Takes a member who left off the household's tasks (BILLIAMVT-64, several since BILLIAMVT-77). */
	@Modifying
	@Query(value = """
			delete from task_assignee a
			using task t
			where t.id = a.task_id and t.household_id = :householdId and a.user_id = :userId""",
			nativeQuery = true)
	int unassignTasks(@Param("householdId") long householdId, @Param("userId") long userId);

	/** The same for days given their own assignees; they stay set, to whoever is left or Anyone. */
	@Modifying
	@Query(value = """
			delete from occurrence_assignee a
			using occurrence o, task t
			where o.id = a.occurrence_id and t.id = o.task_id
			and t.household_id = :householdId and a.user_id = :userId""",
			nativeQuery = true)
	int unassignOccurrences(@Param("householdId") long householdId, @Param("userId") long userId);

	/** Takes a member who left off what they'd started there (BILLIAMVT-78): one-off items. */
	@Modifying
	@Query(value = "update task set started_by = null, started_at = null where household_id = :householdId and started_by = :userId",
			nativeQuery = true)
	int unstartTasks(@Param("householdId") long householdId, @Param("userId") long userId);

	/** The same for days of recurring tasks. */
	@Modifying
	@Query(value = """
			update occurrence o set started_by = null, started_at = null
			from task t
			where t.id = o.task_id and t.household_id = :householdId and o.started_by = :userId""",
			nativeQuery = true)
	int unstartOccurrences(@Param("householdId") long householdId, @Param("userId") long userId);

}
