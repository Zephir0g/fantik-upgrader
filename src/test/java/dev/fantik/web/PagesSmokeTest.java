package dev.fantik.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

/**
 * Сквозная проверка через настоящий HTTP: шаблоны Thymeleaf рендерятся, игрок опознаётся по cookie,
 * форма старта создаёт забег, JSON API отдаёт его состояние.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:pages-smoke-test;DB_CLOSE_DELAY=-1" })
class PagesSmokeTest {

	@Value("${local.server.port}")
	private int port;

	private final HttpClient browser = HttpClient.newBuilder()
			.cookieHandler(new CookieManager())
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private HttpResponse<String> get(String path) throws Exception {
		return browser.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build(),
				HttpResponse.BodyHandlers.ofString());
	}

	private HttpResponse<String> postForm(String path, String form) throws Exception {
		return browser.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form))
				.build(), HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void playerCanStartARunAndSeeItEverywhere() throws Exception {
		HttpResponse<String> home = get("/");
		assertThat(home.statusCode()).isEqualTo(200);
		assertThat(home.body()).contains("FANTIK", "Рогалик", "Свой инвентарь", "Хардкор",
				"Как загрузить инвентарь файлом", "Инвентарь ×2");
		// Недостижимых целей больше нет
		assertThat(home.body()).doesNotContain("100 000", "1 000 000");

		// Без забега на страницу апгрейдера не пускает — возвращает на старт
		// Без забега игровые вкладки не уводят на главную, а предлагают быстрый старт
		for (String tab : new String[] { "/play", "/crash", "/shop" }) {
			HttpResponse<String> page = get(tab);
			assertThat(page.statusCode()).isEqualTo(200);
			assertThat(page.uri().getPath()).isEqualTo(tab);
			assertThat(page.body()).contains("Сначала начни забег", "name=\"next\" value=\"" + tab + "\"");
		}
		HttpResponse<String> achievementsPage = get("/achievements");
		assertThat(achievementsPage.statusCode()).isEqualTo(200);
		assertThat(achievementsPage.body()).contains("Первый прокрут", "Уровень игрока");
		assertThat(get("/api/game/state").statusCode()).isEqualTo(404);

		HttpResponse<String> started = postForm("/start/roguelike", "difficulty=regular&goal=1000");
		assertThat(started.statusCode()).isEqualTo(200);
		assertThat(started.uri().getPath()).isEqualTo("/play");
		assertThat(started.body()).contains("wheelNeedle", "Апгрейд");

		HttpResponse<String> state = get("/api/game/state");
		assertThat(state.statusCode()).isEqualTo(200);
		assertThat(state.body()).contains("\"mode\":\"ROGUELIKE\"", "\"active\":true", "\"inventory\":[{",
				"\"goal\":1000", "\"splitParts\":[2,3,4,5,10]");

		HttpResponse<String> crashPage = get("/crash");
		assertThat(crashPage.statusCode()).isEqualTo(200);
		assertThat(crashPage.body()).contains("crashCanvas", "Запустить ракету", "fairStrip");
		assertThat(get("/shop").body()).contains("Витрина", "shop.js");
		assertThat(get("/api/crash/state").body()).contains("\"recent\":[]", "\"crash\":null", "\"nextSeedHash\":\"");
		// Ракету ещё не запускали — опросу нечего вернуть
		assertThat(get("/api/crash/tick").statusCode()).isEqualTo(204);

		assertThat(get("/").body()).contains("Забег в разгаре");
		assertThat(get("/runs").body()).contains("Завсегдатай", "Идёт");
	}

	@Test
	void dota2IsChosenOnTheStartPageAndPlayedEverywhere() throws Exception {
		HttpResponse<String> home = get("/?game=dota2");
		assertThat(home.body()).contains("Симулятор апгрейдера предметов Dota 2", "name=\"game\" value=\"dota2\"",
				"<span>570</span>/2", "dataset.game = \"dota2\"");

		HttpResponse<String> started = postForm("/start/roguelike", "difficulty=regular&goal=1000&game=dota2");
		assertThat(started.uri().getPath()).isEqualTo("/play");
		assertThat(started.body()).contains("Любая редкость", "Арканы", "dataset.game = \"dota2\"");

		assertThat(get("/api/game/state").body()).contains("\"game\":\"dota2\"", "\"gameTitle\":\"Dota 2\"");
		assertThat(get("/api/market/targets?game=dota2&category=Arcana&size=3").body())
				.contains("\"category\":\"Arcana\"", "Аркана");
		assertThat(get("/api/market/ticker?game=dota2").body()).contains("\"sourceTitle\":\"market.dota2.net\"");
		assertThat(get("/shop").body()).contains("Baby Roshan", "Любая редкость");
		assertThat(get("/runs").body()).contains("game-tag", "Dota 2");
		// После забега на Dota 2 стартовая страница сама предлагает Dota 2
		assertThat(get("/").body()).contains("предметов Dota 2");
	}

	@Test
	void playerCanStartFromAnInventoryFileSavedInTheBrowser() throws Exception {
		String inventoryJson = """
				{"assets": [
				   {"classid": "1", "instanceid": "0", "amount": "1"},
				   {"classid": "2", "instanceid": "0", "amount": "2"}],
				 "descriptions": [
				   {"classid": "1", "instanceid": "0", "icon_url": "aaa",
				    "market_hash_name": "AUG | Eye of Zapems (Field-Tested)", "name_color": "D2D2D2"},
				   {"classid": "2", "instanceid": "0", "icon_url": "bbb",
				    "market_hash_name": "Dreams & Nightmares Case", "name_color": "D2D2D2"}],
				 "total_inventory_count": 3, "success": 1}
				""";
		String boundary = "----fantik-test-boundary";
		String crlf = "\r\n";
		String body = "--" + boundary + crlf
				+ "Content-Disposition: form-data; name=\"steamRef\"" + crlf + crlf + crlf
				+ "--" + boundary + crlf
				+ "Content-Disposition: form-data; name=\"multiplier\"" + crlf + crlf + "2" + crlf
				+ "--" + boundary + crlf
				+ "Content-Disposition: form-data; name=\"inventoryFile\"; filename=\"inventory.json\"" + crlf
				+ "Content-Type: application/json" + crlf + crlf + inventoryJson + crlf
				+ "--" + boundary + "--" + crlf;

		HttpResponse<String> started = browser.send(
				HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/start/steam"))
						.header("Content-Type", "multipart/form-data; boundary=" + boundary)
						.POST(HttpRequest.BodyPublishers.ofString(body))
						.build(),
				HttpResponse.BodyHandlers.ofString());

		assertThat(started.uri().getPath()).isEqualTo("/play");
		String state = get("/api/game/state").body();
		// AUG за 1.45 и два кейса по 1.04
		assertThat(state).contains("\"mode\":\"STEAM\"", "\"startWorth\":3.53", "\"goal\":7.06",
				"AUG | Eye of Zapems (Field-Tested)");
	}

	@Test
	void steamModeWithoutProfileOrFileExplainsWhatIsNeeded() throws Exception {
		HttpResponse<String> response = postForm("/start/steam", "steamRef=&multiplier=2");

		assertThat(response.uri().getPath()).isEqualTo("/");
		assertThat(response.body()).contains("загрузи инвентарь файлом");
	}

	@Test
	void healthCheckAnswersWithoutCreatingAPlayer() throws Exception {
		HttpResponse<String> health = get("/healthz");

		assertThat(health.statusCode()).isEqualTo(200);
		assertThat(health.body()).isEqualTo("ok");
		assertThat(health.headers().firstValue("Set-Cookie")).isEmpty();
	}

	@Test
	void marketApiServesTargetsAndTicker() throws Exception {
		HttpResponse<String> targets = get("/api/market/targets?min=10&max=1000&sort=desc&size=5");
		assertThat(targets.statusCode()).isEqualTo(200);
		assertThat(targets.body()).contains("\"items\":[{", "\"rarityColor\"", "\"price\"");

		HttpResponse<String> ticker = get("/api/market/ticker");
		assertThat(ticker.statusCode()).isEqualTo(200);
		assertThat(ticker.body()).contains("\"sourceTitle\":\"Skinport\"", "\"entries\":[{");

		assertThat(get("/api/market/item?name=No%20Such%20Skin").statusCode()).isEqualTo(404);
	}

	@Test
	void badStartParametersBringThePlayerBackWithAnExplanation() throws Exception {
		HttpResponse<String> response = postForm("/start/roguelike", "difficulty=nightmare&goal=1000");

		assertThat(response.uri().getPath()).isEqualTo("/");
		assertThat(response.body()).contains("Неизвестная сложность");
	}
}
