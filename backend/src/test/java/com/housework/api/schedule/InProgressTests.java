package com.housework.api.schedule;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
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

/** Marking a day or a backlog item in progress (BILLIAMVT-78). */
@IntegrationTest
@Transactional
class InProgressTests {

	private static final ZoneId ZONE = ZoneId.of("America/New_York");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private EntityManager entityManager;

	private final LocalDate today = LocalDate.now(ZONE);

	@Test
	void startingShowsWhoAndStoppingClearsIt() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		long day = occurrenceId(createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}"), today);

		MvcTestResult started = put(pat, "/api/occurrences/%d/progress".formatted(day));

		assertThat(started).hasStatusOk();
		assertThat(text(started, "$.startedByName")).isEqualTo("Pat");
		assertThat(startedByNameOnTheWeek(pat, day)).isEqualTo("Pat");

		MvcTestResult stopped = delete(pat, "/api/occurrences/%d/progress".formatted(day));

		assertThat(stopped).hasStatusOk();
		assertThat(JsonPath.<Object>read(body(stopped), "$.startedById")).isNull();
		assertThat(startedByNameOnTheWeek(pat, day)).isNull();
	}

	@Test
	void someoneElsesStartIsntReplacedButAnyoneCanStopIt() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		String sam = register("sam@example.com", "Sam");
		join(sam, inviteCode(pat));
		long day = occurrenceId(createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}"), today);
		put(pat, "/api/occurrences/%d/progress".formatted(day));

		assertThat(put(sam, "/api/occurrences/%d/progress".formatted(day))).hasStatus(409);
		assertThat(startedByNameOnTheWeek(pat, day)).isEqualTo("Pat");
		assertThat(put(pat, "/api/occurrences/%d/progress".formatted(day))).hasStatusOk();
		assertThat(delete(sam, "/api/occurrences/%d/progress".formatted(day))).hasStatusOk();
		assertThat(put(sam, "/api/occurrences/%d/progress".formatted(day))).hasStatusOk();
		assertThat(startedByNameOnTheWeek(pat, day)).isEqualTo("Sam");
	}

	@Test
	void doneHidesItAndUndoingTheDoneBringsItBack() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		long day = occurrenceId(createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}"), today);
		put(pat, "/api/occurrences/%d/progress".formatted(day));

		MvcTestResult done = put(pat, "/api/occurrences/%d/status".formatted(day), "{\"status\": \"DONE\"}");
		assertThat(JsonPath.<Object>read(body(done), "$.startedById")).isNull();

		MvcTestResult undone = put(pat, "/api/occurrences/%d/status".formatted(day), "{\"status\": \"PENDING\"}");
		assertThat(text(undone, "$.startedByName")).isEqualTo("Pat");
	}

	@Test
	void aStartedDayStaysWhenTheTaskIsEditedOrMovedToToday() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		long taskId = createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}");
		long tomorrow = occurrenceId(taskId, today.plusDays(1));
		put(pat, "/api/occurrences/%d/progress".formatted(tomorrow));

		// A new schedule replaces the task's untouched days, but not a started one
		assertThat(put(pat, "/api/tasks/" + taskId,
				"{\"name\": \"Vacuum\", \"frequency\": \"EVERY_N_DAYS\", \"interval\": 3, \"startsOn\": \"%s\"}"
					.formatted(today.plusDays(2)))).hasStatusOk();
		assertThat(startedByNameOnTheWeek(pat, tomorrow)).isEqualTo("Pat");
		assertThat(countOn(taskId, today.plusDays(3))).isZero();

		// Missed, then moved to today: still in progress
		jdbc.sql("update occurrence set scheduled_date = ?, original_date = ? where id = ?")
			.params(today.minusDays(1), today.minusDays(1), tomorrow)
			.update();
		jdbc.sql("delete from occurrence where task_id = ? and scheduled_date = ?").params(taskId, today).update();
		MvcTestResult rolled = post(pat, "/api/occurrences/roll-forward", "{\"ids\": [%d]}".formatted(tomorrow));
		assertThat(JsonPath.<List<String>>read(body(rolled), "$.moved[*].startedByName")).containsExactly("Pat");
	}

	@Test
	void onlyAPendingDayOfATaskThatStillExists() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		long taskId = createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}");
		long day = occurrenceId(taskId, today);
		put(pat, "/api/occurrences/%d/status".formatted(day), "{\"status\": \"SKIPPED\"}");

		assertThat(put(pat, "/api/occurrences/%d/progress".formatted(day))).hasStatus(409);

		long yesterday = occurrenceId(taskId, today.plusDays(1));
		jdbc.sql("update occurrence set scheduled_date = ?, original_date = ? where id = ?")
			.params(today.minusDays(1), today.minusDays(1), yesterday)
			.update();
		assertThat(delete(pat, "/api/tasks/" + taskId)).hasStatus(204);
		assertThat(put(pat, "/api/occurrences/%d/progress".formatted(yesterday))).hasStatus(409);
	}

	@Test
	void aBacklogItemStaysStartedOnADayAndBackInTheBacklog() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		String sam = register("sam@example.com", "Sam");
		join(sam, inviteCode(pat));
		long item = number(post(pat, "/api/backlog", "{\"name\": \"Hang shelves\"}"), "$.id");

		MvcTestResult started = put(pat, "/api/backlog/%d/progress".formatted(item));
		assertThat(started).hasStatusOk();
		assertThat(number(started, "$.startedById")).isEqualTo(userId("pat@example.com"));
		assertThat(put(sam, "/api/backlog/%d/progress".formatted(item))).hasStatus(409);

		assertThat(put(pat, "/api/backlog/%d/schedule".formatted(item), "{\"date\": \"%s\"}".formatted(today)))
			.hasStatus(204);
		long day = occurrenceId(item, today);
		assertThat(startedByNameOnTheWeek(pat, day)).isEqualTo("Pat");
		assertThat(put(sam, "/api/occurrences/%d/progress".formatted(day))).hasStatus(409);

		// Back to the backlog: still started
		assertThat(delete(pat, "/api/occurrences/" + day)).hasStatus(204);
		assertThat(number(get(pat, "/api/backlog"), "$[0].startedById")).isEqualTo(userId("pat@example.com"));

		MvcTestResult stopped = delete(sam, "/api/backlog/%d/progress".formatted(item));
		assertThat(JsonPath.<Object>read(body(stopped), "$.startedById")).isNull();
	}

	@Test
	void leavingTheHouseholdStopsWhatTheyStarted() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		String sam = register("sam@example.com", "Sam");
		join(sam, inviteCode(pat));
		long day = occurrenceId(createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}"), today);
		long item = number(post(pat, "/api/backlog", "{\"name\": \"Hang shelves\"}"), "$.id");
		put(sam, "/api/occurrences/%d/progress".formatted(day));
		put(sam, "/api/backlog/%d/progress".formatted(item));
		String blair = registerWithHousehold("blair@example.com", "Blair");

		join(sam, inviteCode(blair));

		assertThat(startedByNameOnTheWeek(pat, day)).isNull();
		assertThat(JsonPath.<Object>read(body(get(pat, "/api/backlog")), "$[0].startedById")).isNull();
	}

	@Test
	void onlyTheHouseholdsOwn() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		String blair = registerWithHousehold("blair@example.com", "Blair");
		long day = occurrenceId(createTask(pat, "{\"name\": \"Vacuum\", \"frequency\": \"DAILY\"}"), today);
		long item = number(post(pat, "/api/backlog", "{\"name\": \"Hang shelves\"}"), "$.id");

		assertThat(put(blair, "/api/occurrences/%d/progress".formatted(day))).hasStatus(404);
		assertThat(put(blair, "/api/backlog/%d/progress".formatted(item))).hasStatus(404);
		assertThat(mvc.put().uri("/api/occurrences/%d/progress".formatted(day))).hasStatus(401);
	}

	private String startedByNameOnTheWeek(String token, long occurrenceId) {
		MvcTestResult week = get(token, "/api/schedule?from=%s&to=%s".formatted(today.minusDays(1), today.plusDays(5)));
		List<String> names = JsonPath.read(body(week), "$.occurrences[?(@.id == %d)].startedByName".formatted(occurrenceId));
		assertThat(names).hasSize(1);
		return names.getFirst();
	}

	private long countOn(long taskId, LocalDate date) {
		entityManager.flush();
		return jdbc.sql("select count(*) from occurrence where task_id = ? and scheduled_date = ?")
			.params(taskId, date)
			.query(Long.class)
			.single();
	}

	private long occurrenceId(long taskId, LocalDate originalDate) {
		entityManager.flush();
		return jdbc.sql("select id from occurrence where task_id = ? and original_date = ?")
			.params(taskId, originalDate)
			.query(Long.class)
			.single();
	}

	private long userId(String email) {
		return jdbc.sql("select id from app_user where email = ?").param(email).query(Long.class).single();
	}

	private long createTask(String token, String json) {
		MvcTestResult result = post(token, "/api/tasks", json);
		assertThat(result).hasStatus(201);
		return number(result, "$.id");
	}

	private String register(String email, String displayName) {
		MvcTestResult result = mvc.post()
			.uri("/api/auth/register")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"%s\", \"password\": \"correct-horse\", \"displayName\": \"%s\"}".formatted(email,
					displayName))
			.exchange();
		return JsonPath.read(body(result), "$.token");
	}

	private String registerWithHousehold(String email, String displayName) {
		String token = register(email, displayName);
		post(token, "/api/household", "{\"name\": \"Home\", \"timeZone\": \"%s\"}".formatted(ZONE.getId()));
		return token;
	}

	private String inviteCode(String token) {
		return text(get(token, "/api/household"), "$.inviteCode");
	}

	private void join(String token, String inviteCode) {
		assertThat(post(token, "/api/household/join", "{\"inviteCode\": \"%s\"}".formatted(inviteCode))).hasStatusOk();
	}

	private MvcTestResult post(String token, String uri, String json) {
		return flushed(mvc.post()
			.uri(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange());
	}

	private MvcTestResult put(String token, String uri) {
		return flushed(mvc.put().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange());
	}

	private MvcTestResult put(String token, String uri, String json) {
		return flushed(mvc.put()
			.uri(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange());
	}

	private MvcTestResult delete(String token, String uri) {
		return flushed(mvc.delete().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange());
	}

	private MvcTestResult get(String token, String uri) {
		return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	private MvcTestResult flushed(MvcTestResult result) {
		entityManager.flush();
		entityManager.clear();
		return result;
	}

	private static String text(MvcTestResult result, String path) {
		return JsonPath.read(body(result), path);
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
