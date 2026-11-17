package dev.fantik.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

/** Аккаунт через настоящий HTTP: два «браузера» с отдельными cookie играют одним прогрессом. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:account-pages-test;DB_CLOSE_DELAY=-1" })
class AccountPagesTest {

	@Value("${local.server.port}")
	private int port;

	private HttpClient newBrowser() {
		return HttpClient.newBuilder()
				.cookieHandler(new CookieManager())
				.followRedirects(HttpClient.Redirect.NORMAL)
				.build();
	}

	private HttpResponse<String> get(HttpClient browser, String path) throws Exception {
		return browser.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> post(HttpClient browser, String path, String origin, String... pairs)
			throws Exception {
		StringBuilder form = new StringBuilder();
		for (int i = 0; i < pairs.length; i += 2) {
			form.append(form.isEmpty() ? "" : "&").append(pairs[i]).append('=')
					.append(URLEncoder.encode(pairs[i + 1], StandardCharsets.UTF_8));
		}
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form.toString()));
		if (origin != null) {
			request.header("Origin", origin);
		}
		return browser.send(request.build(), HttpResponse.BodyHandlers.ofString());
	}

	private String runOf(HttpClient browser) throws Exception {
		HttpResponse<String> state = get(browser, "/api/game/state");
		return state.statusCode() == 200 ? state.body().replaceAll("(?s).*\"run\":\\{\"id\":(\\d+).*", "$1") : null;
	}

	@Test
	void guestProgressMovesIntoTheAccountAndFollowsItToAnotherBrowser() throws Exception {
		String self = "http://localhost:" + port;
		String name = "tester" + UUID.randomUUID().toString().substring(0, 6);

		HttpClient laptop = newBrowser();
		assertThat(get(laptop, "/").body()).contains("Ты играешь гостем", "account-link", "Войти");
		post(laptop, "/start/roguelike", self, "difficulty", "regular", "goal", "1000");
		String run = runOf(laptop);
		assertThat(run).isNotNull();

		HttpResponse<String> registered = post(laptop, "/account/register", self,
				"username", name, "password", "secret1", "repeat", "secret1");
		assertThat(registered.uri().getPath()).isEqualTo("/account");
		assertThat(registered.body()).contains("Привет, ", name, "создан", "Выйти");
		assertThat(runOf(laptop)).isEqualTo(run);
		assertThat(get(laptop, "/").body()).doesNotContain("Ты играешь гостем");

		HttpClient phone = newBrowser();
		assertThat(runOf(phone)).isNull();
		HttpResponse<String> loggedIn = post(phone, "/account/login", self, "username", name, "password", "secret1");
		assertThat(loggedIn.uri().getPath()).isEqualTo("/");
		assertThat(loggedIn.body()).contains("С возвращением", "Забег в разгаре");
		assertThat(runOf(phone)).isEqualTo(run);

		// Выход на телефоне: там снова гость без забега, а ноутбук остаётся в аккаунте
		post(phone, "/account/logout", self);
		assertThat(runOf(phone)).isNull();
		assertThat(runOf(laptop)).isEqualTo(run);

		// Выход на ноутбуке: гостевая cookie указывает на прогресс аккаунта — без пароля он закрыт
		post(laptop, "/account/logout", self);
		assertThat(runOf(laptop)).isNull();
		assertThat(get(laptop, "/account").body()).contains("Сохрани прогресс", "Регистрация");
	}

	@Test
	void mistakesAreShownNextToTheForm() throws Exception {
		HttpClient browser = newBrowser();

		HttpResponse<String> wrong = post(browser, "/account/login", null, "username", "nobody-here", "password",
				"whatever");
		assertThat(wrong.uri().getPath()).isEqualTo("/account");
		assertThat(wrong.body()).contains("Неверный ник или пароль", "value=\"nobody-here\"");

		HttpResponse<String> mismatch = post(browser, "/account/register", null, "username", "someone", "password",
				"secret1", "repeat", "secret2");
		assertThat(mismatch.body()).contains("Пароли не совпадают", "value=\"someone\"");
	}

	@Test
	void formsFromOtherSitesAreRefused() throws Exception {
		HttpResponse<String> response = post(newBrowser(), "/account/login", "https://evil.example",
				"username", "someone", "password", "secret1");

		assertThat(response.statusCode()).isEqualTo(403);
	}
}
