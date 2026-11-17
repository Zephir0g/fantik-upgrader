package dev.fantik.progress;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import dev.fantik.game.GameService;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import dev.fantik.game.dto.SplitResult;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.game.dto.UpgradeResult;
import dev.fantik.game.model.GameMode;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.RunStatus;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.SteamGame;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

@SpringBootTest(properties = {
		"fantik.market.auto-refresh=false",
		"fantik.market.cache-dir=src/test/resources/market-cache",
		"spring.datasource.url=jdbc:h2:mem:achievement-test;DB_CLOSE_DELAY=-1" })
class AchievementServiceTest {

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

	@Autowired
	private AchievementService achievements;

	private static String newPlayer() {
		return UUID.randomUUID().toString();
	}

	private static ItemView firstStarter(GameStateView state) {
		return state.inventory().stream().filter(item -> "STARTER".equals(item.origin())).findFirst().orElseThrow();
	}

	private MarketItem cheapestFrom(BigDecimal minPrice) {
		return market.search(null, minPrice, null, null, false, 0, 1).items().get(0);
	}

	private UpgradeResult upgradeAtDoublePrice(String player) {
		ItemView stake = firstStarter(game.state(player).orElseThrow());
		MarketItem target = cheapestFrom(stake.price().multiply(BigDecimal.valueOf(2)));
		return game.upgrade(player, new UpgradeRequest(List.of(stake.id()), null, target.name(), null));
	}

	@Test
	void firstUpgradeUnlocksAnAchievementAndDropsARewardSkinOnlyOnce() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);

		UpgradeResult first = upgradeAtDoublePrice(player);

		ProgressViews.Unlock unlock = first.state().unlocked().stream()
				.filter(u -> u.code().equals("FIRST_SPIN")).findFirst().orElseThrow();
		assertThat(unlock.title()).isEqualTo("Первый прокрут");
		// Награда — скин не дороже 5% стартового капитала ($1000)
		assertThat(unlock.rewardName()).isNotBlank();
		assertThat(unlock.rewardPrice()).isPositive().isLessThanOrEqualTo(new BigDecimal("50"));
		assertThat(first.state().inventory())
				.anyMatch(item -> "REWARD".equals(item.origin()) && item.name().equals(unlock.rewardName()));

		UpgradeResult second = upgradeAtDoublePrice(player);
		assertThat(second.state().unlocked()).noneMatch(u -> u.code().equals("FIRST_SPIN"));
		assertThat(second.state().profile().xp()).isGreaterThanOrEqualTo(2 * 10 + 50);
	}

	@Test
	void unlockNotificationsAreDeliveredOnce() {
		String player = newPlayer();
		game.startRoguelike(player, "regular", GOAL);
		assertThat(upgradeAtDoublePrice(player).state().unlocked()).isNotEmpty();

		assertThat(game.state(player).orElseThrow().unlocked()).isEmpty();
		assertThat(achievements.catalog(player))
				.filteredOn(entry -> entry.code().equals("FIRST_SPIN"))
				.singleElement()
				.satisfies(entry -> assertThat(entry.unlocked()).isTrue());
	}

	@Test
	void splittingIntoTenPartsUnlocksTheSplitter() {
		String player = newPlayer();
		game.startRoguelike(player, "tourist", GOAL);
		ItemView skin = firstStarter(game.state(player).orElseThrow());

		SplitResult result = game.split(player, List.of(skin.id()), 10);

		assertThat(result.state().unlocked()).anyMatch(u -> u.code().equals("SPLITTER"));
	}

	@Test
	void finishedRunGivesABadgeButNoSkin() {
		String player = newPlayer();
		GameRun won = new GameRun(player, GameMode.ROGUELIKE, "hardcore", GOAL, BigDecimal.TEN, BigDecimal.ZERO,
				new BigDecimal("0.05"));
		won.finish(RunStatus.WON);

		achievements.onRunFinished(won);

		assertThat(achievements.catalog(player))
				.filteredOn(ProgressViews.Entry::unlocked)
				.extracting(ProgressViews.Entry::code)
				.containsExactlyInAnyOrder("GOAL", "HARDCORE");
		assertThat(achievements.drainUnseen(player))
				.allSatisfy(unlock -> assertThat(unlock.rewardName()).isNull());
	}

	@Test
	void newPlayerStartsAtLevelOneWithEverythingLocked() {
		String player = newPlayer();

		ProgressViews.Profile profile = achievements.profileView(player);

		assertThat(profile.level()).isEqualTo(1);
		assertThat(profile.total()).isEqualTo(Achievement.values().length);
		assertThat(achievements.catalog(player)).hasSize(Achievement.values().length)
				.noneMatch(ProgressViews.Entry::unlocked);
	}

	@Test
	void eachLevelNeedsMoreExperienceThanThePrevious() {
		assertThat(ProgressViews.Profile.of(0, 0, 0, 0, null).level()).isEqualTo(1);
		assertThat(ProgressViews.Profile.of(99, 0, 0, 0, null).level()).isEqualTo(1);
		ProgressViews.Profile two = ProgressViews.Profile.of(100, 0, 0, 0, null);
		assertThat(two.level()).isEqualTo(2);
		assertThat(two.levelXp()).isZero();
		assertThat(two.levelSize()).isEqualTo(200);
		assertThat(ProgressViews.Profile.of(299, 0, 0, 0, null).level()).isEqualTo(2);
		assertThat(ProgressViews.Profile.of(300, 0, 0, 0, null).level()).isEqualTo(3);
	}
}
