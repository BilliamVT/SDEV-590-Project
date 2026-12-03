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

/** Marking a day done by another household member (BILLIAMVT-75), or by several (BILLIAMVT-77). */
@IntegrationTest
@Transactional
class DoneByTests {

	private static final ZoneId ZONE = ZoneId.of("America/New_York");

	@Autowired
	private MockMvcTester mvc;

	@Autowired
	private JdbcClient jdbc;

	@Autowired
	private EntityManager entityManager;

	private final LocalDate today = LocalDate.now(ZONE);

	private record Member(String token, long id) {
	}

	@Test
	void aDayMarkedDoneBySomeoneElseShowsThemAsTheOneWhoDidIt() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		long taskId = createDailyTask(pat.token(), null);
		long id = occurrenceId(taskId, today);

		MvcTestResult result = status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [%d]}".formatted(sam.id()));

		assertThat(result).hasStatusOk();
		// Sam gets the credit; Pat is still who marked it
		assertThat(JsonPath.<List<String>>read(body(result), "$.doneBy[*].displayName")).containsExactly("Sam");
		assertThat(number(result, "$.completedById")).isEqualTo(pat.id());
		assertThat(JsonPath.<List<String>>read(body(get(pat.token(), "/api/tasks/" + taskId)), "$.lastDone.byNames"))
			.containsExactly("Sam");
	}

	@Test
	void withoutDoneByItsTheCaller() {
		Member pat = register("pat@example.com", "Pat");
		long id = occurrenceId(createDailyTask(pat.token(), null), today);

		MvcTestResult result = status(pat.token(), id, "{\"status\": \"DONE\"}");

		assertThat(number(result, "$.completedById")).isEqualTo(pat.id());
		assertThat(JsonPath.<List<String>>read(body(result), "$.doneBy[*].displayName")).containsExactly("Pat");
	}

	@Test
	void onlyAMemberCanBePickedAndADayAlreadyDoneStaysAsItWas() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		Member blair = register("blair@example.com", "Blair");
		long taskId = createDailyTask(pat.token(), null);
		long id = occurrenceId(taskId, today);

		assertThat(status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [%d]}".formatted(blair.id())))
			.hasStatus(400);
		// Already done by Pat on another phone: marking it done by Sam changes nothing (the screen reloads)
		changeStatus(pat.token(), id, "DONE");
		MvcTestResult again = status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [%d]}".formatted(sam.id()));
		assertThat(number(again, "$.completedById")).isEqualTo(pat.id());
		assertThat(JsonPath.<List<String>>read(body(again), "$.doneBy[*].displayName")).containsExactly("Pat");
	}

	@Test
	void aBacklogItemDoneOnAnEarlierDayCanBeDoneBySomeoneElse() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		long itemId = number(post(pat.token(), "/api/backlog", "{\"name\": \"Hang shelves\"}"), "$.id");

		assertThat(post(pat.token(), "/api/backlog/" + itemId + "/done",
				"{\"date\": \"%s\", \"doneByIds\": [%d]}".formatted(today.minusDays(1), sam.id()))).hasStatus(204);
		entityManager.flush();
		entityManager.clear();

		assertThat(JsonPath.<List<String>>read(body(schedule(pat.token(), today.minusDays(1), today.minusDays(1))),
				"$.occurrences[0].doneBy[*].displayName")).containsExactly("Sam");
	}

	@Test
	void aDayDoneTogetherCreditsEveryoneByName() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		long taskId = createDailyTask(pat.token(), null);
		long id = occurrenceId(taskId, today);

		// Repeats count once; names come back in display-name order
		MvcTestResult result = status(sam.token(), id,
				"{\"status\": \"DONE\", \"doneByIds\": [%d, %d, %d]}".formatted(sam.id(), pat.id(), sam.id()));

		assertThat(result).hasStatusOk();
		assertThat(JsonPath.<List<String>>read(body(result), "$.doneBy[*].displayName")).containsExactly("Pat", "Sam");
		assertThat(number(result, "$.completedById")).isEqualTo(sam.id());
		assertThat(JsonPath.<List<String>>read(body(get(pat.token(), "/api/tasks/" + taskId)), "$.lastDone.byNames"))
			.containsExactly("Pat", "Sam");
		assertThat(jdbc.sql("select count(*) from occurrence_done_by where occurrence_id = ?").param(id)
			.query(Long.class).single()).isEqualTo(2);
	}

	@Test
	void undoingOrSkippingClearsWhoDidIt() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		long id = occurrenceId(createDailyTask(pat.token(), null), today);
		status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [%d, %d]}".formatted(pat.id(), sam.id()));

		MvcTestResult undone = status(pat.token(), id, "{\"status\": \"PENDING\"}");
		assertThat(JsonPath.<List<?>>read(body(undone), "$.doneBy")).isEmpty();

		status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [%d]}".formatted(sam.id()));
		MvcTestResult skipped = status(pat.token(), id, "{\"status\": \"SKIPPED\"}");
		assertThat(JsonPath.<List<?>>read(body(skipped), "$.doneBy")).isEmpty();
		assertThat(number(skipped, "$.completedById")).isEqualTo(pat.id());
	}

	@Test
	void doneNeedsSomeoneAndOnlyMembers() {
		Member pat = register("pat@example.com", "Pat");
		Member blair = register("blair@example.com", "Blair");
		long id = occurrenceId(createDailyTask(pat.token(), null), today);

		assertThat(status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": []}")).hasStatus(400);
		assertThat(status(pat.token(), id, "{\"status\": \"DONE\", \"doneByIds\": [null]}")).hasStatus(400);
		assertThat(status(pat.token(), id,
				"{\"status\": \"DONE\", \"doneByIds\": [%d, %d]}".formatted(pat.id(), blair.id()))).hasStatus(400);
		// Who did it only matters for Done
		assertThat(status(pat.token(), id, "{\"status\": \"SKIPPED\", \"doneByIds\": []}")).hasStatusOk();
	}

	@Test
	void aBacklogItemCanBeDoneTogether() {
		Member pat = register("pat@example.com", "Pat");
		Member sam = joinHouseholdOf(pat, "sam@example.com", "Sam");
		long itemId = number(post(pat.token(), "/api/backlog", "{\"name\": \"Hang shelves\"}"), "$.id");

		assertThat(post(pat.token(), "/api/backlog/" + itemId + "/done",
				"{\"date\": \"%s\", \"doneByIds\": []}".formatted(today))).hasStatus(400);
		assertThat(post(pat.token(), "/api/backlog/" + itemId + "/done",
				"{\"date\": \"%s\", \"doneByIds\": [%d, %d]}".formatted(today, sam.id(), pat.id()))).hasStatus(204);
		entityManager.flush();
		entityManager.clear();

		MvcTestResult day = schedule(pat.token(), today, today);
		assertThat(JsonPath.<List<String>>read(body(day), "$.occurrences[0].doneBy[*].displayName"))
			.containsExactly("Pat", "Sam");
		assertThat(number(day, "$.occurrences[0].completedById")).isEqualTo(pat.id());
	}

	private MvcTestResult status(String token, long id, String json) {
		MvcTestResult result = mvc.put()
			.uri("/api/occurrences/{id}/status", id)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
		entityManager.flush();
		entityManager.clear();
		return result;
	}

	private void changeStatus(String token, long id, String status) {
		assertThat(mvc.put()
			.uri("/api/occurrences/{id}/status", id)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"status\": \"%s\"}".formatted(status))).hasStatusOk();
		entityManager.flush();
		entityManager.clear();
	}

	private long createDailyTask(String token, Long assigneeId) {
		MvcTestResult result = post(token, "/api/tasks",
				"{\"name\": \"Dishes\", \"frequency\": \"DAILY\", \"assigneeIds\": %s}".formatted(ids(assigneeId)));
		assertThat(result).hasStatus(201);
		return ((Number) JsonPath.read(body(result), "$.id")).longValue();
	}

	private long occurrenceId(long taskId, LocalDate originalDate) {
		entityManager.flush();
		return jdbc.sql("select id from occurrence where task_id = ? and original_date = ?")
			.params(taskId, originalDate)
			.query(Long.class)
			.single();
	}

	private Member register(String email, String name) {
		MvcTestResult registered = mvc.post()
			.uri("/api/auth/register")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"%s\", \"password\": \"correct-horse\", \"displayName\": \"%s\"}".formatted(email, name))
			.exchange();
		String token = text(registered, "$.token");
		post(token, "/api/household", "{\"name\": \"Home\", \"timeZone\": \"%s\"}".formatted(ZONE.getId()));
		return new Member(token, number(registered, "$.user.id"));
	}

	private Member joinHouseholdOf(Member owner, String email, String name) {
		Member member = register(email, name);
		join(member.token(), inviteCode(owner.token()));
		return member;
	}

	private void join(String token, String inviteCode) {
		assertThat(post(token, "/api/household/join", "{\"inviteCode\": \"%s\"}".formatted(inviteCode))).hasStatusOk();
		entityManager.flush();
		entityManager.clear();
	}

	private String inviteCode(String token) {
		return text(get(token, "/api/household"), "$.inviteCode");
	}

	private MvcTestResult post(String token, String uri, String json) {
		return mvc.post()
			.uri(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
	}

	private MvcTestResult get(String token, String uri) {
		return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	private MvcTestResult schedule(String token, LocalDate from, LocalDate to) {
		return get(token, "/api/schedule?from=%s&to=%s".formatted(from, to));
	}

	private static long number(MvcTestResult result, String path) {
		return ((Number) JsonPath.read(body(result), path)).longValue();
	}

	private static String text(MvcTestResult result, String path) {
		return JsonPath.read(body(result), path);
	}

	/** One member as a JSON list, or [] for Anyone. */
	private static String ids(Long id) {
		return id == null ? "[]" : "[" + id + "]";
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
