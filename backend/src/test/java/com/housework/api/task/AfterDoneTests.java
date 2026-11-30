package com.housework.api.task;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.IntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/** "Count from when it's done" (BILLIAMVT-63). */
@IntegrationTest
@Transactional
class AfterDoneTests {

	private static final ZoneId ZONE = ZoneId.of("America/New_York");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private EntityManager entityManager;

	private final LocalDate today = LocalDate.now(ZONE);

	@Test
	void doneEarlyTheNextOneCountsFromToday() {
		String token = register();
		// Every 3 days from tomorrow: tomorrow, +4, +7, …
		long taskId = everyThreeDaysFromTomorrow(token, true);

		assertThat(changeStatus(token, day(taskId, today.plusDays(1)), "DONE")).hasStatusOk();

		// Done today, so the next is today + 3, not tomorrow + 3
		assertThat(pendingDays(taskId)).startsWith(today.plusDays(3), today.plusDays(6));
		assertThat(pendingDays(taskId)).doesNotContain(today.plusDays(4));
		assertThat(statusOn(taskId, today.plusDays(1))).isEqualTo("DONE");
	}

	@Test
	void doneLateTheNextOneCountsFromToday() {
		String token = register();
		long taskId = everyThreeDaysFromTomorrow(token, true);
		// Tomorrow's day missed two days ago, as if overdue
		long missed = day(taskId, today.plusDays(1));
		jdbc.sql("update occurrence set scheduled_date = ?, original_date = ? where id = ?")
			.params(today.minusDays(2), today.minusDays(2), missed)
			.update();

		assertThat(changeStatus(token, missed, "DONE")).hasStatusOk();

		assertThat(pendingDays(taskId)).startsWith(today.plusDays(3), today.plusDays(6));
	}

	@Test
	void skippingDoesntMoveTheNextOne() {
		String token = register();
		long taskId = everyThreeDaysFromTomorrow(token, true);

		assertThat(changeStatus(token, day(taskId, today.plusDays(1)), "SKIPPED")).hasStatusOk();

		assertThat(pendingDays(taskId)).startsWith(today.plusDays(4), today.plusDays(7));
	}

	@Test
	void undoingTheDonePutsTheScheduleBack() {
		String token = register();
		long taskId = everyThreeDaysFromTomorrow(token, true);
		long first = day(taskId, today.plusDays(1));
		changeStatus(token, first, "DONE");

		assertThat(changeStatus(token, first, "PENDING")).hasStatusOk();

		assertThat(pendingDays(taskId)).startsWith(today.plusDays(1), today.plusDays(4), today.plusDays(7));
		assertThat(jdbc.sql("select starts_on from task where id = ?").param(taskId).query(LocalDate.class).single())
			.isEqualTo(today.plusDays(1));
	}

	@Test
	void aFixedScheduleIsntMovedByADone() {
		String token = register();
		long taskId = everyThreeDaysFromTomorrow(token, false);

		changeStatus(token, day(taskId, today.plusDays(1)), "DONE");

		assertThat(pendingDays(taskId)).startsWith(today.plusDays(4), today.plusDays(7));
	}

	@Test
	void everyFewWeeksNextOnTheChosenWeekdayAfterTheInterval() {
		String token = register();
		LocalDate tomorrow = today.plusDays(1);
		long taskId = createTask(token, """
				{"name": "Mop", "frequency": "EVERY_N_WEEKS", "interval": 2, "daysOfWeek": ["%s"],
				 "startsOn": "%s", "afterDone": true}""".formatted(tomorrow.getDayOfWeek(), tomorrow));

		changeStatus(token, day(taskId, tomorrow), "DONE");

		LocalDate next = today.plusWeeks(2).with(TemporalAdjusters.nextOrSame(tomorrow.getDayOfWeek()));
		assertThat(pendingDays(taskId)).first().isEqualTo(next);
	}

	@Test
	void everyFewMonthsMovesToTheDoneDaysDayOfTheMonth() {
		String token = register();
		LocalDate tomorrow = today.plusDays(1);
		long taskId = createTask(token, """
				{"name": "Filter", "frequency": "EVERY_N_MONTHS", "interval": 2, "startsOn": "%s", "afterDone": true}"""
			.formatted(tomorrow));

		changeStatus(token, day(taskId, tomorrow), "DONE");

		LocalDate next = today.plusMonths(2);
		assertThat(jdbc.sql("select starts_on from task where id = ?").param(taskId).query(LocalDate.class).single())
			.isEqualTo(next);
		String rule = jdbc.sql("select recurrence_rule from task where id = ?").param(taskId).query(String.class).single();
		assertThat(rule).contains("BYMONTHDAY=" + (next.getDayOfMonth() > 28 ? -1 : next.getDayOfMonth()));
	}

	@Test
	void theTaskSaysSoAndOnlyIntervalSchedulesCanUseIt() {
		String token = register();
		long taskId = everyThreeDaysFromTomorrow(token, true);

		MvcTestResult task = get(token, "/api/tasks/" + taskId);
		assertThat(JsonPath.<String>read(body(task), "$.schedule")).isEqualTo("Every 3 days after it's done");
		assertThat(JsonPath.<Boolean>read(body(task), "$.afterDone")).isTrue();
		assertThat(JsonPath.<List<Boolean>>read(body(get(token, "/api/schedule?from=%s&to=%s".formatted(today,
				today.plusDays(6)))), "$.occurrences[*].afterDone")).containsOnly(true);

		assertThat(post(token, "/api/tasks", "{\"name\": \"Dishes\", \"frequency\": \"DAILY\", \"afterDone\": true}"))
			.hasStatus(400);
		assertThat(post(token, "/api/tasks",
				"{\"name\": \"Bins\", \"frequency\": \"WEEKLY\", \"daysOfWeek\": [\"MONDAY\"], \"afterDone\": true}"))
			.hasStatus(400);
	}

	private long everyThreeDaysFromTomorrow(String token, boolean afterDone) {
		return createTask(token, """
				{"name": "Water plants", "frequency": "EVERY_N_DAYS", "interval": 3, "startsOn": "%s", "afterDone": %s}"""
			.formatted(today.plusDays(1), afterDone));
	}

	private List<LocalDate> pendingDays(long taskId) {
		entityManager.flush();
		return jdbc.sql("select scheduled_date from occurrence where task_id = ? and status = 'PENDING' order by 1")
			.param(taskId)
			.query(LocalDate.class)
			.list();
	}

	private String statusOn(long taskId, LocalDate date) {
		return jdbc.sql("select status from occurrence where task_id = ? and scheduled_date = ?")
			.params(taskId, date)
			.query(String.class)
			.single();
	}

	private long day(long taskId, LocalDate originalDate) {
		entityManager.flush();
		return jdbc.sql("select id from occurrence where task_id = ? and original_date = ?")
			.params(taskId, originalDate)
			.query(Long.class)
			.single();
	}

	private MvcTestResult changeStatus(String token, long id, String status) {
		MvcTestResult result = mvc.put()
			.uri("/api/occurrences/{id}/status", id)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\": \"%s\"}".formatted(status))
			.exchange();
		entityManager.flush();
		entityManager.clear();
		return result;
	}

	private long createTask(String token, String json) {
		MvcTestResult result = post(token, "/api/tasks", json);
		assertThat(result).hasStatus(201);
		return ((Number) JsonPath.read(body(result), "$.id")).longValue();
	}

	private String register() {
		MvcTestResult registered = mvc.post()
			.uri("/api/auth/register")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"pat@example.com\", \"password\": \"correct-horse\", \"displayName\": \"Pat\"}")
			.exchange();
		String token = JsonPath.read(body(registered), "$.token");
		post(token, "/api/household", "{\"name\": \"Home\", \"timeZone\": \"%s\"}".formatted(ZONE.getId()));
		return token;
	}

	private MvcTestResult post(String token, String uri, String json) {
		MvcTestResult result = mvc.post()
			.uri(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
		entityManager.flush();
		entityManager.clear();
		return result;
	}

	private MvcTestResult get(String token, String uri) {
		return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	private static String body(MvcTestResult result) {
		try {
			return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
		}
		catch (UnsupportedEncodingException ex) {
			throw new IllegalStateException(ex);
		}
	}

}
