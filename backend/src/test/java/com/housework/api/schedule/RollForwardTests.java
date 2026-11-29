package com.housework.api.schedule;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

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

/** Moving every overdue day to today in one go, and undoing it (BILLIAMVT-62). */
@IntegrationTest
@Transactional
class RollForwardTests {

	private static final ZoneId ZONE = ZoneId.of("America/New_York");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private EntityManager entityManager;

	private final LocalDate today = LocalDate.now(ZONE);

	@Test
	void overdueDaysMoveToTodayWithoutDoublingUpATask() {
		String token = register("pat@example.com");
		// Dishes every day: it already has today, so its two overdue days are skipped
		long dishes = createTask(token, "{\"name\": \"Dishes\", \"frequency\": \"DAILY\"}");
		long dishesYesterday = overdue(dishes, today.plusDays(1), today.minusDays(1));
		long dishesBefore = overdue(dishes, today.plusDays(2), today.minusDays(2));
		// Mop every 3 days from tomorrow: no day today, so the latest overdue day moves and the older is skipped
		long mop = createTask(token,
				"{\"name\": \"Mop\", \"frequency\": \"EVERY_N_DAYS\", \"interval\": 3, \"startsOn\": \"%s\"}"
					.formatted(today.plusDays(1)));
		long mopYesterday = overdue(mop, today.plusDays(1), today.minusDays(1));
		long mopBefore = overdue(mop, today.plusDays(4), today.minusDays(4));
		// A one-off item on a day moves like any other
		long shelves = number(post(token, "/api/backlog", "{\"name\": \"Hang shelves\", \"date\": \"%s\"}".formatted(today)),
				"$.id");
		long shelvesDay = overdue(shelves, today, today.minusDays(3));

		MvcTestResult result = rollForward(token, dishesYesterday, dishesBefore, mopYesterday, mopBefore, shelvesDay);

		assertThat(result).hasStatusOk();
		assertThat(ids(result, "$.moved[*].id")).containsExactlyInAnyOrder(mopYesterday, shelvesDay);
		assertThat(ids(result, "$.skipped[*].id")).containsExactlyInAnyOrder(dishesYesterday, dishesBefore, mopBefore);
		assertThat(JsonPath.<List<String>>read(body(result), "$.moved[*].date")).containsOnly(today.toString());
		assertThat(JsonPath.<List<Boolean>>read(body(result), "$.moved[*].overdue")).containsOnly(false);
		assertThat(statusOf(dishesYesterday)).isEqualTo("SKIPPED");
		assertThat(dateOf(mopYesterday)).isEqualTo(today);
		assertThat(statusOf(mopBefore)).isEqualTo("SKIPPED");
		assertThat(dateOf(mopBefore)).isEqualTo(today.minusDays(4));
	}

	@Test
	void undoPutsTheDaysBackAsTheyWere() {
		String token = register("pat@example.com");
		long dishes = createTask(token, "{\"name\": \"Dishes\", \"frequency\": \"DAILY\"}");
		long skippedDay = overdue(dishes, today.plusDays(1), today.minusDays(1));
		long mop = createTask(token,
				"{\"name\": \"Mop\", \"frequency\": \"EVERY_N_DAYS\", \"interval\": 3, \"startsOn\": \"%s\"}"
					.formatted(today.plusDays(1)));
		long movedDay = overdue(mop, today.plusDays(1), today.minusDays(2));
		assertThat(rollForward(token, skippedDay, movedDay)).hasStatusOk();

		MvcTestResult undone = undo(token, "{\"moved\": [{\"id\": %d, \"date\": \"%s\"}], \"skipped\": [%d]}"
			.formatted(movedDay, today.minusDays(2), skippedDay));

		assertThat(undone).hasStatusOk();
		assertThat(dateOf(movedDay)).isEqualTo(today.minusDays(2));
		assertThat(statusOf(skippedDay)).isEqualTo("PENDING");
		assertThat(JsonPath.<List<Boolean>>read(body(undone), "$.moved[*].overdue")).containsOnly(true);
	}

	@Test
	void nothingChangesIfADayChangedInTheMeantime() {
		String token = register("pat@example.com");
		long dishes = createTask(token, "{\"name\": \"Dishes\", \"frequency\": \"DAILY\"}");
		long overdueDay = overdue(dishes, today.plusDays(1), today.minusDays(1));
		long doneDay = overdue(dishes, today.plusDays(2), today.minusDays(2));
		jdbc.sql("update occurrence set status = 'DONE' where id = ?").param(doneDay).update();
		long todaysDay = occurrenceId(dishes, today);

		// Done on another phone meanwhile, or not overdue at all: refused, and the other day stays put
		assertThat(rollForward(token, overdueDay, doneDay)).hasStatus(409);
		assertThat(rollForward(token, todaysDay)).hasStatus(409);
		assertThat(statusOf(overdueDay)).isEqualTo("PENDING");
		assertThat(dateOf(overdueDay)).isEqualTo(today.minusDays(1));
	}

	@Test
	void onlyTheHouseholdsOwnDaysAndOnlyRealUndos() {
		String pat = register("pat@example.com");
		String blair = register("blair@example.com");
		long dishes = createTask(pat, "{\"name\": \"Dishes\", \"frequency\": \"DAILY\"}");
		long overdueDay = overdue(dishes, today.plusDays(1), today.minusDays(1));

		assertThat(rollForward(blair, overdueDay)).hasStatus(404);
		assertThat(mvc.post()
			.uri("/api/occurrences/roll-forward")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"ids\": [%d]}".formatted(overdueDay))).hasStatus(401);
		assertThat(post(pat, "/api/occurrences/roll-forward", "{\"ids\": []}")).hasStatus(400);
		// Undo can't be used to move a day that wasn't rolled forward into the past
		assertThat(undo(pat, "{\"moved\": [{\"id\": %d, \"date\": \"%s\"}], \"skipped\": []}"
			.formatted(occurrenceId(dishes, today.plusDays(3)), today.minusDays(5)))).hasStatus(409);
	}

	/** Moves a generated day into the past, as if it had been missed; returns its id. */
	private long overdue(long taskId, LocalDate generatedOn, LocalDate pastDay) {
		long id = occurrenceId(taskId, generatedOn);
		jdbc.sql("update occurrence set scheduled_date = ?, original_date = ? where id = ?")
			.params(pastDay, pastDay, id)
			.update();
		return id;
	}

	private MvcTestResult rollForward(String token, long... ids) {
		StringBuilder json = new StringBuilder();
		for (long id : ids) {
			json.append(json.isEmpty() ? "" : ", ").append(id);
		}
		return post(token, "/api/occurrences/roll-forward", "{\"ids\": [%s]}".formatted(json));
	}

	private MvcTestResult undo(String token, String json) {
		return post(token, "/api/occurrences/roll-forward/undo", json);
	}

	private String statusOf(long id) {
		return jdbc.sql("select status from occurrence where id = ?").param(id).query(String.class).single();
	}

	private LocalDate dateOf(long id) {
		return jdbc.sql("select scheduled_date from occurrence where id = ?").param(id).query(LocalDate.class).single();
	}

	private long occurrenceId(long taskId, LocalDate originalDate) {
		entityManager.flush();
		return jdbc.sql("select id from occurrence where task_id = ? and original_date = ?")
			.params(taskId, originalDate)
			.query(Long.class)
			.single();
	}

	private long createTask(String token, String json) {
		MvcTestResult result = post(token, "/api/tasks", json);
		assertThat(result).hasStatus(201);
		return number(result, "$.id");
	}

	private String register(String email) {
		MvcTestResult registered = mvc.post()
			.uri("/api/auth/register")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"%s\", \"password\": \"correct-horse\", \"displayName\": \"Pat\"}".formatted(email))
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

	private static List<Long> ids(MvcTestResult result, String path) {
		return JsonPath.<List<Number>>read(body(result), path).stream().map(Number::longValue).toList();
	}

	private static long number(MvcTestResult result, String path) {
		return ((Number) JsonPath.read(body(result), path)).longValue();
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
