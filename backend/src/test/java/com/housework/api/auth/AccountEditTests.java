package com.housework.api.auth;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import com.jayway.jsonpath.JsonPath;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;
import org.springframework.transaction.annotation.Transactional;

import com.housework.api.IntegrationTest;

import static org.assertj.core.api.Assertions.assertThat;

/** Changing my name and password (BILLIAMVT-68). */
@IntegrationTest
@Transactional
class AccountEditTests {

	@Autowired
	private MockMvcTester mvc;

	@Test
	void aNewNameShowsToTheWholeHousehold() {
		String pat = registerWithHousehold("pat@example.com", "Pat");
		String sam = register("sam@example.com", "Sam");
		join(sam, inviteCode(pat));

		MvcTestResult renamed = put(pat, "/api/me", "{\"displayName\": \"  Patricia Lee  \"}");

		assertThat(renamed).hasStatusOk();
		assertThat(text(renamed, "$.displayName")).isEqualTo("Patricia Lee");
		assertThat(text(get(pat, "/api/me"), "$.displayName")).isEqualTo("Patricia Lee");
		assertThat(JsonPath.<List<String>>read(body(get(sam, "/api/household")), "$.members[*].displayName"))
			.contains("Patricia Lee");
	}

	@Test
	void aNameFollowsTheRegistrationRules() {
		String pat = registerWithHousehold("pat@example.com", "Pat");

		assertThat(put(pat, "/api/me", "{\"displayName\": \"   \"}")).hasStatus(400);
		assertThat(put(pat, "/api/me", "{\"displayName\": \"%s\"}".formatted("x".repeat(101)))).hasStatus(400);
		assertThat(text(get(pat, "/api/me"), "$.displayName")).isEqualTo("Pat");
	}

	@Test
	void aNewPasswordWorksAndTheSessionGoesOn() {
		String pat = registerWithHousehold("pat@example.com", "Pat");

		assertThat(put(pat, "/api/me/password",
				"{\"currentPassword\": \"correct-horse\", \"newPassword\": \"battery-staple\"}")).hasStatus(204);

		assertThat(get(pat, "/api/me")).hasStatusOk();
		assertThat(login("pat@example.com", "battery-staple")).hasStatusOk();
		assertThat(login("pat@example.com", "correct-horse")).hasStatus(401);
	}

	@Test
	void aWrongCurrentPasswordChangesNothing() {
		String pat = registerWithHousehold("pat@example.com", "Pat");

		MvcTestResult result = put(pat, "/api/me/password",
				"{\"currentPassword\": \"wrong-password\", \"newPassword\": \"battery-staple\"}");

		assertThat(result).hasStatus(403);
		assertThat(body(result)).contains("Password is incorrect");
		assertThat(login("pat@example.com", "correct-horse")).hasStatusOk();
	}

	@Test
	void aNewPasswordFollowsTheRegistrationRules() {
		String pat = registerWithHousehold("pat@example.com", "Pat");

		assertThat(put(pat, "/api/me/password", "{\"currentPassword\": \"correct-horse\", \"newPassword\": \"short\"}"))
			.hasStatus(400);
		assertThat(mvc.put()
			.uri("/api/me/password")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"currentPassword\": \"correct-horse\", \"newPassword\": \"battery-staple\"}")).hasStatus(401);
		assertThat(login("pat@example.com", "correct-horse")).hasStatusOk();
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
		mvc.post()
			.uri("/api/household")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"name\": \"Home\", \"timeZone\": \"America/New_York\"}")
			.exchange();
		return token;
	}

	private String inviteCode(String token) {
		return text(get(token, "/api/household"), "$.inviteCode");
	}

	private void join(String token, String inviteCode) {
		mvc.post()
			.uri("/api/household/join")
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"inviteCode\": \"%s\"}".formatted(inviteCode))
			.exchange();
	}

	private MvcTestResult put(String token, String uri, String json) {
		return mvc.put()
			.uri(uri)
			.header(HttpHeaders.AUTHORIZATION, "Bearer " + token)
			.contentType(MediaType.APPLICATION_JSON)
			.content(json)
			.exchange();
	}

	private MvcTestResult get(String token, String uri) {
		return mvc.get().uri(uri).header(HttpHeaders.AUTHORIZATION, "Bearer " + token).exchange();
	}

	private MvcTestResult login(String email, String password) {
		return mvc.post()
			.uri("/api/auth/login")
			.contentType(MediaType.APPLICATION_JSON)
			.content("{\"email\": \"%s\", \"password\": \"%s\"}".formatted(email, password))
			.exchange();
	}

	private static String text(MvcTestResult result, String path) {
		return JsonPath.read(body(result), path);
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
