package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.UUID;

import dev.fantik.game.dto.BuyResult;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import dev.fantik.game.dto.RunView;
import dev.fantik.game.dto.SplitResult;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.game.dto.UpgradeResult;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.SteamGame;
import dev.fantik.steam.SteamInventoryClient.SteamInventory;
import dev.fantik.steam.SteamInventoryClient.SteamItem;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Правила игры на настоящем Spring-контексте, но без сети: рынок поднимается из маленького
 * кэша цен в src/test/resources/market-cache (144 скина от $0.03 до ~$55 000).
 */
@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:game-service-test;DB_CLOSE_DELAY=-1" })
class GameServiceTest {

	private static final BigDecimal GOAL = new BigDecimal("10000");

	@Autowired
	private GameService game;

	@Autowired
	private Markets markets;

	/** Рынок CS2: на нём идут забеги, начатые без выбора игры. */
	private MarketService market;

	@BeforeEach
	void cs2Market() {
		market = markets.of(SteamGame.CS2);
	}

	private static String newPlayer() {
		return UUID.randomUUID().toString();
	}

	private GameStateView stateOf(String player) {
		return game.state(player).orElseThrow();
	}

	private static String codeOf(Throwable error) {
		return ((GameException) error).code();
	}

	/** Самый дешёвый скин не дешевле заданной цены. */
	private MarketItem cheapestFrom(BigDecimal minPrice) {
		return market.search(null, minPrice, null, null, false, 0, 1).items().get(0);
	}

	/**
	 * За достижения (первый апгрейд, нож в наборе и т. п.) в инвентарь падают награды. Они проверяются
	 * в AchievementServiceTest, а здесь капитал сравнивается без них.
	 */
	private static BigDecimal rewards(GameStateView state) {
		return state.inventory().stream().filter(item -> "REWARD".equals(item.origin()))
				.map(ItemView::price).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	private static BigDecimal worthWithoutRewards(GameStateView state) {
		return state.run().netWorth().subtract(rewards(state));
	}

	private static ItemView firstStarter(GameStateView state) {
		return state.inventory().stream().filter(item -> "STARTER".equals(item.origin())).findFirst().orElseThrow();
	}

	@Test
	void roguelikeStartsWithExactlyTheBudget() {
		String player = newPlayer();

		game.startRoguelike(player, "regular", GOAL);

		GameStateView state = stateOf(player);
		assertThat(state.run().active()).isTrue();
		assertThat(state.run().mode()).isEqualTo("ROGUELIKE");
		assertThat(state.inventory()).isNotEmpty();
		assertThat(state.run().startWorth()).isEqualByComparingTo("100");
		assertThat(worthWithoutRewards(state)).isEqualByComparingTo("100");
		assertThat(state.run().balance().add(state.run().inventoryValue()).subtract(rewards(state)))
				.isEqualByComparingTo("100");
		assertThat(state.run().houseEdge()).isEqualByComparingTo("0.03");
	}

	@Test
	void upgradeBurnsTheStakeAndPaysOutOnlyOnWin() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);
		GameStateView before = stateOf(player);
		ItemView stake = firstStarter(before);
		MarketItem target = cheapestFrom(stake.price().multiply(BigDecimal.valueOf(2)));

		UpgradeResult result = game.upgrade(player,
				new UpgradeRequest(List.of(stake.id()), null, target.name(), null));

		GameStateView after = result.state();
		assertThat(result.stake()).isEqualByComparingTo(stake.price());
		assertThat(result.chance()).isEqualByComparingTo(
				stake.price().divide(target.price(), UpgradeMath.SCALE, RoundingMode.DOWN));
		assertThat(result.success()).isEqualTo(result.roll().compareTo(result.chance()) < 0);
		assertThat(after.inventory()).noneMatch(item -> item.id().equals(stake.id()));
		assertThat(after.run().upgrades()).isEqualTo(1);
		assertThat(after.history()).hasSize(1);

		BigDecimal expectedWorth = worthWithoutRewards(before).subtract(stake.price());
		if (result.success()) {
			expectedWorth = expectedWorth.add(target.price());
			assertThat(after.inventory())
					.anyMatch(item -> item.id().equals(result.wonItemId()) && item.name().equals(target.name()));
			assertThat(after.run().wins()).isEqualTo(1);
		}
		else {
			assertThat(result.wonItemId()).isNull();
			assertThat(after.run().wins()).isZero();
		}
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo(expectedWorth);
	}

	@Test
	void rejectsTargetsOutsideTheChanceCorridorWithoutTouchingTheStake() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		GameStateView before = stateOf(player);
		ItemView stake = before.inventory().get(0);
		String cheapest = cheapestFrom(BigDecimal.ZERO).name();
		String priciest = market.search(null, null, null, null, true, 0, 1).items().get(0).name();

		assertThatThrownBy(() -> game.upgrade(player, new UpgradeRequest(List.of(stake.id()), null, cheapest, null)))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("CHANCE_TOO_HIGH");
		assertThatThrownBy(() -> game.upgrade(player, new UpgradeRequest(List.of(stake.id()), null, priciest, null)))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("CHANCE_TOO_LOW");

		GameStateView after = stateOf(player);
		assertThat(after.inventory()).hasSameSizeAs(before.inventory());
		assertThat(after.run().upgrades()).isZero();
	}

	@Test
	void refusesToSpinWhenThePlayerSawADifferentChance() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		ItemView stake = stateOf(player).inventory().get(0);
		MarketItem target = cheapestFrom(stake.price().multiply(BigDecimal.valueOf(2)));

		// Игрок "видел" шанс 90%, а по текущим ценам он около 48%
		UpgradeRequest stale = new UpgradeRequest(List.of(stake.id()), null, target.name(), new BigDecimal("0.9"));

		assertThatThrownBy(() -> game.upgrade(player, stale))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("PRICE_CHANGED");
		assertThat(stateOf(player).inventory()).anyMatch(item -> item.id().equals(stake.id()));
	}

	@Test
	void cannotStakeMoreBalanceThanThereIs() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		String target = cheapestFrom(new BigDecimal("500")).name();

		assertThatThrownBy(() -> game.upgrade(player,
				new UpgradeRequest(List.of(), new BigDecimal("250"), target, null)))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("NOT_ENOUGH_BALANCE");
	}

	@Test
	void sellingMovesValueToBalanceAndKeepsNetWorth() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		GameStateView before = stateOf(player);
		List<Long> starter = before.inventory().stream().filter(item -> "STARTER".equals(item.origin()))
				.map(ItemView::id).toList();

		GameStateView after = game.sell(player, starter);

		assertThat(after.inventory()).noneMatch(item -> "STARTER".equals(item.origin()));
		assertThat(after.run().balance()).isEqualByComparingTo("100");
		assertThat(after.run().netWorth()).isEqualByComparingTo(before.run().netWorth());
		assertThat(after.run().active()).isTrue();
	}

	@Test
	void runEndsWhenEverythingIsLostAndNoFurtherSpinsAreAllowed() {
		String player = newPlayer();
		game.startRoguelike(player, "hardcore", GOAL);
		GameStateView state = game.sell(player, stateOf(player).inventory().stream().map(ItemView::id).toList());

		// Ва-банк на самую дорогую из доступных целей (шанс ~0.1%), пока забег не закончится
		for (int spin = 0; spin < 200 && state.run().active(); spin++) {
			RunView run = state.run();
			List<Long> items = state.inventory().stream().map(ItemView::id).limit(12).toList();
			BigDecimal stake = state.inventory().stream().limit(12).map(ItemView::price)
					.reduce(run.balance(), BigDecimal::add);
			BigDecimal ceiling = stake.multiply(BigDecimal.ONE.subtract(run.houseEdge()))
					.divide(state.rules().minChance(), 2, RoundingMode.DOWN);
			String target = market.search(null, null, ceiling, null, true, 0, 1).items().get(0).name();
			state = game.upgrade(player, new UpgradeRequest(items, run.balance(), target, null)).state();
		}

		assertThat(state.run().active()).isFalse();
		assertThat(state.run().status()).isIn("BUSTED", "WON");
		if (state.run().status().equals("BUSTED")) {
			assertThat(state.run().netWorth()).isEqualByComparingTo("0");
		}
		String anyTarget = cheapestFrom(BigDecimal.ONE).name();
		assertThatThrownBy(() -> game.upgrade(player,
				new UpgradeRequest(List.of(), new BigDecimal("0.01"), anyTarget, null)))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("NO_ACTIVE_RUN");
	}

	@Test
	void startingANewRunAbandonsTheCurrentOne() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		Long firstRun = stateOf(player).run().id();

		game.startRoguelike(player, "hardcore", GOAL);

		assertThat(stateOf(player).run().id()).isNotEqualTo(firstRun);
		assertThat(game.history(player))
				.filteredOn(run -> run.id().equals(firstRun))
				.singleElement()
				.satisfies(run -> assertThat(run.status()).isEqualTo("ABANDONED"));
	}

	@Test
	void steamModeImportsOnlyItemsTheMarketCanPrice() {
		String player = newPlayer();
		MarketItem rifle = cheapestFrom(new BigDecimal("20"));
		SteamInventory inventory = new SteamInventory("76561190000000000", "tester", List.of(
				new SteamItem(rifle.name(), "https://example.invalid/rifle.png", "#d32ce6"),
				new SteamItem(rifle.name(), "https://example.invalid/rifle.png", "#d32ce6"),
				new SteamItem("Dreams & Nightmares Case", "https://example.invalid/case.png", null),
				new SteamItem("Service Medal That Nobody Sells", null, null)));

		game.startSteam(player, inventory, new BigDecimal("5"));

		GameStateView state = stateOf(player);
		BigDecimal expected = rifle.price().multiply(BigDecimal.valueOf(2)).add(new BigDecimal("1.04"));
		// цель в этом режиме — стоимость инвентаря, умноженная на выбранный множитель
		assertThat(state.run().goal()).isEqualByComparingTo(expected.multiply(BigDecimal.valueOf(5)));
		assertThat(state.run().mode()).isEqualTo("STEAM");
		assertThat(state.run().steamName()).isEqualTo("tester");
		assertThat(state.inventory()).hasSize(3);
		assertThat(state.run().netWorth()).isEqualByComparingTo(expected);
		assertThat(state.run().houseEdge()).isEqualByComparingTo("0.05");
	}

	@Test
	void buyingASkinMovesBalanceIntoInventoryAtTheMarketPrice() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		GameStateView before = game.sell(player, stateOf(player).inventory().stream().map(ItemView::id).toList());
		MarketItem skin = cheapestFrom(new BigDecimal("20"));

		BuyResult bought = game.buy(player, skin.name(), skin.price());

		GameStateView after = bought.state();
		assertThat(bought.price()).isEqualByComparingTo(skin.price());
		assertThat(after.inventory()).filteredOn(item -> "BOUGHT".equals(item.origin())).singleElement().satisfies(item -> {
			assertThat(item.id()).isEqualTo(bought.itemId());
			assertThat(item.name()).isEqualTo(skin.name());
			assertThat(item.origin()).isEqualTo("BOUGHT");
		});
		assertThat(after.run().balance()).isEqualByComparingTo(before.run().balance().subtract(skin.price()));
		// Покупка — обмен по рыночной цене: капитал не меняется (награда за первую покупку — сверху)
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo(worthWithoutRewards(before));
	}

	@Test
	void cannotBuyWhatTheBalanceDoesNotCover() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		MarketItem tooExpensive = cheapestFrom(new BigDecimal("500"));

		assertThatThrownBy(() -> game.buy(player, tooExpensive.name(), tooExpensive.price()))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("NOT_ENOUGH_BALANCE");
	}

	@Test
	void refusesToBuyIfTheSkinGotMoreExpensiveThanThePlayerSaw() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		game.sell(player, stateOf(player).inventory().stream().map(ItemView::id).toList());
		MarketItem skin = cheapestFrom(new BigDecimal("20"));

		assertThatThrownBy(() -> game.buy(player, skin.name(), skin.price().subtract(BigDecimal.ONE)))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("PRICE_CHANGED");
		// А если скин, наоборот, подешевел — покупаем по новой, более низкой цене
		assertThat(game.buy(player, skin.name(), skin.price().add(BigDecimal.ONE)).price())
				.isEqualByComparingTo(skin.price());
	}

	@Test
	void steamGoalMultiplierMustBeOneOfTheConfiguredOnes() {
		SteamInventory inventory = new SteamInventory(null, null,
				List.of(new SteamItem(cheapestFrom(new BigDecimal("20")).name(), null, null)));

		assertThatThrownBy(() -> game.startSteam(newPlayer(), inventory, new BigDecimal("3")))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("BAD_GOAL");
	}

	@Test
	void goalMustBeAboveTheStartingBudget() {
		// у "Туриста" бюджет $1000 — цель $500 бессмысленна
		assertThatThrownBy(() -> game.startRoguelike(newPlayer(), "tourist", new BigDecimal("500")))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("GOAL_TOO_LOW");
	}

	@Test
	void splittingSwapsASkinForCheaperOnesWithoutChangingNetWorth() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);
		GameStateView before = stateOf(player);
		ItemView priciest = firstStarter(before);
		BigDecimal ceiling = priciest.price().divide(BigDecimal.valueOf(5), 2, RoundingMode.DOWN);

		SplitResult result = game.split(player, List.of(priciest.id()), 5);

		GameStateView after = result.state();
		assertThat(result.newItemIds()).isNotEmpty().hasSizeLessThanOrEqualTo(5);
		assertThat(after.inventory()).noneMatch(item -> item.id().equals(priciest.id()));
		assertThat(after.inventory())
				.filteredOn(item -> result.newItemIds().contains(item.id()))
				.hasSameSizeAs(result.newItemIds())
				.allSatisfy(piece -> {
					assertThat(piece.price()).isLessThanOrEqualTo(ceiling);
					assertThat(piece.name()).isNotEqualTo(priciest.name());
				});
		assertThat(after.inventory().stream().filter(item -> !"REWARD".equals(item.origin())).count())
				.isEqualTo(before.inventory().stream().filter(item -> !"REWARD".equals(item.origin())).count() - 1
						+ result.newItemIds().size());
		// Что не добрали скинами, ушло на баланс — капитал тот же до цента
		assertThat(after.run().balance()).isEqualByComparingTo(before.run().balance().add(result.toBalance()));
		assertThat(worthWithoutRewards(after)).isEqualByComparingTo(worthWithoutRewards(before));
		assertThat(after.run().upgrades()).isZero();
	}

	@Test
	void splitsSeveralSkinsAtOnce() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);
		GameStateView before = stateOf(player);
		List<Long> two = before.inventory().stream().limit(2).map(ItemView::id).toList();

		SplitResult result = game.split(player, two, 2);

		assertThat(result.newItemIds()).hasSizeBetween(2, 4);
		assertThat(result.state().inventory()).noneMatch(item -> two.contains(item.id()));
		assertThat(worthWithoutRewards(result.state())).isEqualByComparingTo(worthWithoutRewards(before));
	}

	@Test
	void refusesToSplitIntoAnUnsupportedNumberOfParts() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		Long item = stateOf(player).inventory().get(0).id();

		assertThatThrownBy(() -> game.split(player, List.of(item), 7))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("BAD_SPLIT");
	}

	@Test
	void refusesToSplitSkinsWorthPennies() {
		String player = newPlayer();
		MarketItem penny = cheapestFrom(BigDecimal.ZERO); // $0.03 в тестовом кэше
		game.startSteam(player, new SteamInventory(null, null, List.of(
				new SteamItem(penny.name(), null, null),
				new SteamItem(cheapestFrom(new BigDecimal("20")).name(), null, null))), new BigDecimal("2"));
		GameStateView before = stateOf(player);
		Long pennyId = before.inventory().stream()
				.filter(item -> item.name().equals(penny.name())).findFirst().orElseThrow().id();

		assertThatThrownBy(() -> game.split(player, List.of(pennyId), 2))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("TOO_CHEAP_TO_SPLIT");
		assertThat(stateOf(player).inventory()).hasSameSizeAs(before.inventory());
	}

	@Test
	void goalMustBeOneOfTheConfiguredOnes() {
		assertThatThrownBy(() -> game.startRoguelike(newPlayer(), "regular", new BigDecimal("12345")))
				.isInstanceOf(GameException.class)
				.extracting(GameServiceTest::codeOf).isEqualTo("BAD_GOAL");
	}
}
