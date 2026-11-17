package dev.fantik.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import dev.fantik.account.AccountService;
import dev.fantik.game.CrashService;
import dev.fantik.game.GameException;
import dev.fantik.game.GameService;
import dev.fantik.game.dto.CrashStartRequest;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import dev.fantik.progress.ProgressViews;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Всё, что пишет в базу, — на настоящем PostgreSQL (на хостинге прогресс хранится в нём). Ловит то,
 * чего не видно на H2: зарезервированные слова в именах колонок, типы, запросы.
 */
@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache" })
class PostgresCompatibilityTest {

	private static EmbeddedPostgres postgres;

	@DynamicPropertySource
	static void database(DynamicPropertyRegistry registry) throws IOException {
		postgres = EmbeddedPostgres.builder().start();
		registry.add("spring.datasource.url", () -> postgres.getJdbcUrl("postgres", "postgres"));
		registry.add("spring.datasource.username", () -> "postgres");
		registry.add("spring.datasource.password", () -> "");
	}

	@AfterAll
	static void stop() throws IOException {
		if (postgres != null) {
			postgres.close();
		}
	}

	@Autowired
	private JdbcTemplate jdbc;

	@Autowired
	private GameService game;

	@Autowired
	private CrashService crash;

	@Autowired
	private Markets markets;

	/** Рынок CS2: на нём идут забеги, начатые без выбора игры. */
	private MarketService market;

	@BeforeEach
	void cs2Market() {
		market = markets.of(SteamGame.CS2);
	}

	@Autowired
	private AchievementService achievements;

	@Autowired
	private AccountService accounts;

	private static ItemView firstStarter(GameStateView state) {
		return state.inventory().stream().filter(item -> "STARTER".equals(item.origin())).findFirst().orElseThrow();
	}

	private GameStateView stateOf(String player) {
		return game.state(player).orElseThrow();
	}

	@Test
	void wholeGameRunsOnPostgres() {
		assertThat(jdbc.queryForObject("select version()", String.class)).startsWith("PostgreSQL");
		String player = UUID.randomUUID().toString();

		game.startRoguelike(player, "tourist", new BigDecimal("10000"));

		// Апгрейд
		ItemView stake = firstStarter(stateOf(player));
		MarketItem target = market.search(null, stake.price().multiply(BigDecimal.valueOf(2)), null, null, false, 0, 1)
				.items().get(0);
		game.upgrade(player, new UpgradeRequest(List.of(stake.id()), null, target.name(), null));

		// Дробление
		game.split(player, List.of(firstStarter(stateOf(player)).id()), 2);

		// Креш: ставка и вывод (ракета могла взорваться сразу — тогда вывода не будет)
		crash.start(player, new CrashStartRequest(List.of(firstStarter(stateOf(player)).id()), null, null, "pg-test"));
		try {
			crash.cashOut(player);
		}
		catch (GameException rocketAlreadyCrashed) {
			// для проверки базы это неважно
		}
		assertThat(crash.state(player)).isPresent();

		// Продажа и покупка
		List<Long> starters = stateOf(player).inventory().stream()
				.filter(item -> "STARTER".equals(item.origin())).map(ItemView::id).toList();
		if (!starters.isEmpty()) {
			game.sell(player, starters);
		}
		MarketItem cheap = market.search(null, new BigDecimal("0.10"), null, null, false, 0, 1).items().get(0);
		game.buy(player, cheap.name(), cheap.price());

		// Аккаунт поверх этого прогресса
		AccountService.SignedIn signedIn = accounts.register(player, "pg_" + player.substring(0, 6), "secret1",
				"secret1", "127.0.0.1");
		assertThat(accounts.bySession(signedIn.token())).isPresent();
		assertThat(accounts.login("pg_" + player.substring(0, 6), "secret1", "127.0.0.1").account().playerId())
				.isEqualTo(player);

		assertThat(game.history(player)).hasSize(1);
		assertThat(achievements.catalog(player)).anyMatch(ProgressViews.Entry::unlocked);
		assertThat(achievements.profileView(player).xp()).isPositive();

		// Тот же игрок переходит на Dota 2: колонка игры и запрос «играл ли в другую игру»
		game.startRoguelike(player, SteamGame.DOTA2, "tourist", new BigDecimal("10000"));
		assertThat(stateOf(player).run().game()).isEqualTo("dota2");
		assertThat(game.lastGame(player)).isEqualTo(SteamGame.DOTA2);
		assertThat(achievements.catalog(player)).filteredOn(entry -> entry.code().equals("BOTH_GAMES"))
				.singleElement().satisfies(entry -> assertThat(entry.unlocked()).isTrue());
		assertThat(game.history(player)).hasSize(2);
	}
}
