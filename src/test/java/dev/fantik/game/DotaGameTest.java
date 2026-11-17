package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import dev.fantik.game.dto.BuyResult;
import dev.fantik.game.dto.CrashStartRequest;
import dev.fantik.game.dto.CrashView;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.game.dto.UpgradeResult;
import dev.fantik.game.model.GameMode;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.InventoryItem;
import dev.fantik.game.model.ItemOrigin;
import dev.fantik.game.repo.GameRunRepository;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import dev.fantik.steam.SteamInventoryClient;
import dev.fantik.steam.SteamInventoryClient.SteamInventory;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Забег на предметах Dota 2: всё, что игрок получает и на что ставит, берётся с рынка Dota 2, а
 * рынок CS2 при этом не участвует. Цены — из маленького снимка в market-cache/dota2.
 */
@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:dota-game-test;DB_CLOSE_DELAY=-1" })
class DotaGameTest {

	private static final BigDecimal GOAL = new BigDecimal("10000");

	@Autowired
	private GameService game;

	@Autowired
	private CrashService crash;

	@Autowired
	private Markets markets;

	@Autowired
	private AchievementService achievements;

	@Autowired
	private SteamInventoryClient steam;

	@Autowired
	private GameRunRepository runs;

	private static String newPlayer() {
		return UUID.randomUUID().toString();
	}

	private MarketService dota() {
		return markets.of(SteamGame.DOTA2);
	}

	private static ItemView firstStarter(GameStateView state) {
		return state.inventory().stream().filter(item -> "STARTER".equals(item.origin())).findFirst().orElseThrow();
	}

	private void assertAllDota(GameStateView state) {
		assertThat(state.inventory()).isNotEmpty().allSatisfy(item -> {
			assertThat(dota().quote(item.name())).as(item.name()).isPresent();
			assertThat(markets.of(SteamGame.CS2).quote(item.name())).as(item.name()).isEmpty();
		});
	}

	@Test
	void eachGameHasItsOwnMarket() {
		assertThat(dota().isReady()).isTrue();
		assertThat(dota().feed().sourceTitle()).isEqualTo("market.dota2.net");
		assertThat(markets.of(SteamGame.CS2).feed().sourceTitle()).isNotEqualTo("market.dota2.net");
		assertThat(dota().find("Manifold Paradox")).get()
				.satisfies(item -> assertThat(item.meta().category()).isEqualTo("Arcana"));
		assertThat(markets.of(SteamGame.CS2).find("Manifold Paradox")).isEmpty();
	}

	@Test
	void aDotaRunStartsWithDotaItemsAndUpgradesIntoDotaItems() {
		String player = newPlayer();
		game.startRoguelike(player, SteamGame.DOTA2, "tourist", GOAL);

		GameStateView state = game.state(player).orElseThrow();
		assertThat(state.run().game()).isEqualTo("dota2");
		assertThat(state.run().gameTitle()).isEqualTo("Dota 2");
		assertAllDota(state);
		// У косметики Dota 2 нет второй части имени — карточка показывает качество или редкость
		assertThat(state.inventory()).allSatisfy(item -> assertThat(item.subtitle()).isNotBlank());

		ItemView stake = firstStarter(state);
		MarketItem target = dota().search(null, stake.price().multiply(BigDecimal.valueOf(2)), null, null, false, 0, 1)
				.items().get(0);
		UpgradeResult result = game.upgrade(player, new UpgradeRequest(List.of(stake.id()), null, target.name(), null));

		assertThat(result.target().name()).isEqualTo(target.name());
		assertAllDota(result.state());

		// Цель с рынка CS2 в забеге Dota 2 не найти
		ItemView next = firstStarter(result.state());
		assertThatThrownBy(() -> game.upgrade(player,
				new UpgradeRequest(List.of(next.id()), null, "AK-47 | Redline (Field-Tested)", null)))
				.isInstanceOf(GameException.class)
				.hasMessageContaining("пропал");
	}

	@Test
	void shopAndCrashPayInDotaItemsAndAnArcanaCountsAsAKnife() {
		String player = newPlayer();
		game.startRoguelike(player, SteamGame.DOTA2, "tourist", GOAL);
		List<Long> starters = game.state(player).orElseThrow().inventory().stream()
				.filter(item -> "STARTER".equals(item.origin())).map(ItemView::id).toList();
		GameStateView sold = game.sell(player, starters);

		MarketItem arcana = dota().search(null, null, sold.run().balance(), "Arcana", true, 0, 1).items().get(0);
		BuyResult bought = game.buy(player, arcana.name(), arcana.price());

		assertThat(bought.state().inventory()).anyMatch(item -> item.name().equals(arcana.name()));
		// Аркана в Dota 2 — то же, что нож в CS2; стартовый набор не в счёт, покупка — в счёт
		assertThat(achievements.catalog(player)).filteredOn(entry -> entry.code().equals("KNIFE"))
				.singleElement().satisfies(entry -> assertThat(entry.unlocked()).isTrue());
		assertAllDota(bought.state());

		crash.start(player, new CrashStartRequest(null, new BigDecimal("20"), null, "dota-test"));
		try {
			crash.cashOut(player);
		}
		catch (GameException rocketAlreadyCrashed) {
			return; // ракета взорвалась на ×1.00 — приза нет, проверять нечего
		}
		CrashView round = crash.state(player).orElseThrow().game().crash();
		if (round.prize() != null) {
			assertThat(dota().find(round.prize().name())).isPresent();
		}
		assertAllDota(game.state(player).orElseThrow());
	}

	@Test
	void anArcanaCountsOnlyWhenItWasWonNotHandedOutInTheStarterKit() {
		String player = newPlayer();
		GameRun run = runs.save(new GameRun(player, SteamGame.DOTA2, GameMode.ROGUELIKE, "tourist", GOAL,
				new BigDecimal("1000"), BigDecimal.ZERO, BigDecimal.ZERO));
		InventoryItem fromKit = new InventoryItem(run.getId(), "Manifold Paradox", null, "#ade55c",
				new BigDecimal("20"), ItemOrigin.STARTER);

		assertThat(achievements.onInventory(run, List.of(fromKit))).isFalse();
		assertThat(knifeUnlocked(player)).isFalse();

		InventoryItem won = new InventoryItem(run.getId(), "Manifold Paradox", null, "#ade55c", new BigDecimal("20"),
				ItemOrigin.UPGRADE);
		achievements.onInventory(run, List.of(won));
		assertThat(knifeUnlocked(player)).isTrue();
	}

	private boolean knifeUnlocked(String player) {
		return achievements.catalog(player).stream()
				.anyMatch(entry -> entry.code().equals("KNIFE") && entry.unlocked());
	}

	@Test
	void ownInventoryModeReadsADota2InventoryFile() {
		String inventoryJson = """
				{"assets": [
				   {"classid": "644964380", "instanceid": "0", "amount": "1"},
				   {"classid": "231580917", "instanceid": "0", "amount": "1"}],
				 "descriptions": [
				   {"classid": "644964380", "instanceid": "0", "icon_url": "arcana",
				    "market_hash_name": "Manifold Paradox", "name_color": "D2D2D2",
				    "tags": [{"category": "Rarity", "color": "ade55c"}]},
				   {"classid": "231580917", "instanceid": "0", "icon_url": "hook",
				    "market_hash_name": "Dragonclaw Hook", "name_color": "D2D2D2"}],
				 "total_inventory_count": 2, "success": 1}
				""";
		SteamInventory inventory = steam.parse(List.of(inventoryJson.getBytes(StandardCharsets.UTF_8)),
				SteamGame.DOTA2);
		String player = newPlayer();

		game.startSteam(player, inventory, BigDecimal.valueOf(2));

		GameStateView state = game.state(player).orElseThrow();
		BigDecimal expected = dota().quote("Manifold Paradox").orElseThrow().price()
				.add(dota().quote("Dragonclaw Hook").orElseThrow().price());
		assertThat(state.run().game()).isEqualTo("dota2");
		assertThat(state.run().startWorth()).isEqualByComparingTo(expected);
		assertThat(state.inventory()).extracting(ItemView::name)
				.contains("Manifold Paradox", "Dragonclaw Hook");
	}

	@Test
	void playingBothGamesUnlocksTwoWorlds() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);
		assertThat(achievements.catalog(player)).filteredOn(entry -> entry.code().equals("BOTH_GAMES"))
				.singleElement().satisfies(entry -> assertThat(entry.unlocked()).isFalse());

		game.startRoguelike(player, SteamGame.DOTA2, "tourist", GOAL);

		assertThat(achievements.catalog(player)).filteredOn(entry -> entry.code().equals("BOTH_GAMES"))
				.singleElement().satisfies(entry -> assertThat(entry.unlocked()).isTrue());
		assertThat(game.lastGame(player)).isEqualTo(SteamGame.DOTA2);
	}
}
