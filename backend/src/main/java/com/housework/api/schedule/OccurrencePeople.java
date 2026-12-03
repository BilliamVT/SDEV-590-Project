package com.housework.api.schedule;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import com.housework.api.household.HouseholdDtos.MemberResponse;
import com.housework.api.schedule.ScheduleDtos.OccurrenceResponse;
import com.housework.api.schedule.ScheduleDtos.ScheduledOccurrence;

/**
 * The people on a day (BILLIAMVT-77): everyone who did it, and who it's assigned to (its own
 * assignees once set, otherwise its task's). Read in one query per kind for a whole week, by
 * display name, so the names come in the same order everywhere.
 */
@Component
public class OccurrencePeople {

	private final JdbcClient jdbc;

	OccurrencePeople(JdbcClient jdbc) {
		this.jdbc = jdbc;
	}

	/** Schedule rows as responses, with their people. */
	public List<OccurrenceResponse> respond(List<ScheduledOccurrence> rows, LocalDate today) {
		if (rows.isEmpty()) {
			return List.of();
		}
		List<Long> ids = rows.stream().map(ScheduledOccurrence::id).toList();
		Map<Long, List<MemberResponse>> doneBy = doneBy(ids);
		Map<Long, List<MemberResponse>> own = people("occurrence_assignee", "occurrence_id", ids);
		Map<Long, List<MemberResponse>> tasks = people("task_assignee", "task_id",
				rows.stream().map(ScheduledOccurrence::taskId).distinct().toList());
		return rows.stream()
			.map(row -> OccurrenceResponse.from(row, today, doneBy.getOrDefault(row.id(), List.of()),
					row.assignmentSet() ? own.getOrDefault(row.id(), List.of())
							: tasks.getOrDefault(row.taskId(), List.of())))
			.toList();
	}

	public OccurrenceResponse respond(ScheduledOccurrence row, LocalDate today) {
		return respond(List.of(row), today).getFirst();
	}

	/** Everyone who did each of these days, by occurrence id; days nobody did are left out. */
	public Map<Long, List<MemberResponse>> doneBy(Collection<Long> occurrenceIds) {
		return people("occurrence_done_by", "occurrence_id", occurrenceIds);
	}

	/** The fixed table and column names come from this class only, never from a request. */
	private Map<Long, List<MemberResponse>> people(String table, String key, Collection<Long> ids) {
		Map<Long, List<MemberResponse>> found = new HashMap<>();
		if (ids.isEmpty()) {
			return found;
		}
		jdbc.sql("""
				select p.%s as owner, u.id, u.display_name
				from %s p join app_user u on u.id = p.user_id
				where p.%s in (:ids)
				order by u.display_name, u.id""".formatted(key, table, key))
			.param("ids", ids)
			.query((rs, n) -> {
				found.computeIfAbsent(rs.getLong("owner"), k -> new ArrayList<>())
					.add(new MemberResponse(rs.getLong("id"), rs.getString("display_name")));
				return null;
			})
			.list();
		return found;
	}

}
