package dev.fantik.progress;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import dev.fantik.game.SkinKitGenerator;
import dev.fantik.game.model.CrashRound;
import dev.fantik.game.model.CrashStatus;
import dev.fantik.game.model.GameMode;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.InventoryItem;
import dev.fantik.game.model.ItemOrigin;
import dev.fantik.game.model.RunStatus;
import dev.fantik.game.repo.GameRunRepository;
import dev.fantik.game.repo.InventoryItemRepository;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.SkinMeta;
import dev.fantik.market.SteamGame;
import org.springframework.stereotype.Service;

/**
 * Опыт, уровни и достижения. Вызывается из игровых сервисов внутри их транзакций; сам
 * транзакций не открывает. Награды кладёт прямо в инвентарь текущего забега.
 */
@Service
public class AchievementService {

	private static final int XP_UPGRADE = 10;
	private static final int XP_UPGRADE_WIN = 15;
	private static final int XP_CRASH = 10;
	private static final int XP_CASHOUT = 10;
	private static final int XP_SPLIT = 5;
	private static final int XP_BUY = 2;
	private static final int XP_ACHIEVEMENT = 50;
	private static final int SPINS_FOR_REGULAR = 50;

	private static final BigDecimal SNIPER_CHANCE = new BigDecimal("0.10");
	private static final BigDecimal MIRACLE_CHANCE = new BigDecimal("0.02");
	private static final BigDecimal HIGH_FLYER = new BigDecimal("5");
	private static final BigDecimal COSMONAUT = new BigDecimal("20");
	private static final BigDecimal GREED = new BigDecimal("10");

	private final PlayerProfileRepository profiles;
	private final PlayerAchievementRepository achievements;
	private final InventoryItemRepository items;
	private final GameRunRepository runs;
	private final SkinKitGenerator kits;
	private final Markets markets;
	private final SecureRandom random = new SecureRandom();

	public AchievementService(PlayerProfileRepository profiles, PlayerAchievementRepository achievements,
			InventoryItemRepository items, GameRunRepository runs, SkinKitGenerator kits, Markets markets) {
		this.profiles = profiles;
		this.achievements = achievements;
		this.items = items;
		this.runs = runs;
		this.kits = kits;
		this.markets = markets;
	}

	/** Забег начат: если раньше игрок играл в другую игру — «Два мира». */
	public void onRunStarted(GameRun run) {
		if (runs.playedOtherGame(run.getPlayerId(), run.getSteamGame().code())) {
			unlock(run, Achievement.BOTH_GAMES);
		}
	}

	// ------------------------------------------------------------------ события игры

	public void onUpgrade(GameRun run, BigDecimal chance, boolean won) {
		PlayerProfile profile = profile(run.getPlayerId());
		profile.recordUpgrade(won);
		profile.addXp(XP_UPGRADE + (won ? XP_UPGRADE_WIN : 0));
		unlock(run, Achievement.FIRST_SPIN);
		if (won) {
			unlock(run, Achievement.FIRST_WIN);
			if (chance.compareTo(SNIPER_CHANCE) < 0) {
				unlock(run, Achievement.SNIPER);
			}
			if (chance.compareTo(MIRACLE_CHANCE) < 0) {
				unlock(run, Achievement.MIRACLE);
			}
			if (profile.getWinStreak() >= 3) {
				unlock(run, Achievement.HOT_HAND);
			}
		}
		checkSpins(run, profile);
	}

	public void onCrashStarted(GameRun run) {
		PlayerProfile profile = profile(run.getPlayerId());
		profile.recordCrashRound();
		profile.addXp(XP_CRASH);
		checkSpins(run, profile);
	}

	public void onCrashFinished(GameRun run, CrashRound round) {
		if (round.getStatus() == CrashStatus.CASHED) {
			PlayerProfile profile = profile(run.getPlayerId());
			profile.recordCashout(round.getCashoutMultiplier());
			profile.addXp(XP_CASHOUT);
			unlock(run, Achievement.PILOT);
			if (round.getCashoutMultiplier().compareTo(HIGH_FLYER) >= 0) {
				unlock(run, Achievement.HIGH_FLYER);
			}
			if (round.getCashoutMultiplier().compareTo(COSMONAUT) >= 0) {
				unlock(run, Achievement.COSMONAUT);
			}
		}
		else {
			if (round.getCrashPoint().compareTo(BigDecimal.ONE) <= 0) {
				unlock(run, Achievement.LAUNCH_PAD);
			}
			if (round.getCrashPoint().compareTo(GREED) >= 0) {
				unlock(run, Achievement.GREED);
			}
		}
	}

	public void onSplit(GameRun run, int parts) {
		profile(run.getPlayerId()).addXp(XP_SPLIT);
		if (parts >= 10) {
			unlock(run, Achievement.SPLITTER);
		}
	}

	public void onBuy(GameRun run) {
		profile(run.getPlayerId()).addXp(XP_BUY);
		unlock(run, Achievement.SHOPPER);
	}

	/**
	 * Проверяет инвентарь на главные редкости: нож и перчатки в CS2, аркану и Unusual-предмет в Dota 2.
	 * Считаются только предметы, добытые в игре: апгрейдом, крешем, покупкой, дроблением или наградой.
	 *
	 * @return true, если выдана награда и инвентарь изменился
	 */
	public boolean onInventory(GameRun run, List<InventoryItem> owned) {
		boolean dota = run.getSteamGame() == SteamGame.DOTA2;
		MarketService market = markets.of(run.getSteamGame());
		boolean knife = false;
		boolean gloves = false;
		for (InventoryItem item : owned) {
			// Засчитывается только добытое в игре: стартовый набор и импорт из Steam — не «получил»
			if (item.getOrigin() == ItemOrigin.STARTER || item.getOrigin() == ItemOrigin.STEAM) {
				continue;
			}
			String name = item.getMarketHashName();
			if (dota) {
				gloves |= name.startsWith("Unusual ");
			}
			else if (!name.startsWith("★")) {
				continue;
			}
			String category = market.find(name).map(MarketItem::meta).map(SkinMeta::category).orElse("");
			knife |= dota ? "Arcana".equals(category) : "Knives".equals(category);
			gloves |= !dota && "Gloves".equals(category);
		}
		boolean changed = false;
		if (knife) {
			changed |= unlock(run, Achievement.KNIFE);
		}
		if (gloves) {
			changed |= unlock(run, Achievement.GLOVES);
		}
		return changed;
	}

	/** Забег завершён: значки за итог. Вызывать можно сколько угодно раз — достижение одно. */
	public void onRunFinished(GameRun run) {
		if (run.getStatus() == RunStatus.WON) {
			unlock(run, Achievement.GOAL);
			if ("hardcore".equals(run.getDifficulty())) {
				unlock(run, Achievement.HARDCORE);
			}
			if (run.getMode() == GameMode.STEAM) {
				unlock(run, Achievement.OWN_WAY);
			}
		}
		else if (run.getStatus() == RunStatus.BUSTED) {
			unlock(run, Achievement.BUST);
		}
	}

	// ------------------------------------------------------------------ чтение

	/** Достижения, о которых игрок ещё не знает; после вызова они считаются показанными. */
	public List<ProgressViews.Unlock> drainUnseen(String playerId) {
		List<ProgressViews.Unlock> fresh = new ArrayList<>();
		for (PlayerAchievement record : achievements.findByPlayerIdAndNotifiedFalseOrderByIdAsc(playerId)) {
			Achievement a = record.achievement();
			fresh.add(new ProgressViews.Unlock(a.name(), a.icon(), a.title(), a.description(),
					record.getRewardName(), record.getRewardImage(), record.getRewardPrice()));
			record.markNotified();
		}
		return fresh;
	}

	public ProgressViews.Profile profileView(String playerId) {
		Optional<PlayerProfile> profile = profiles.findById(playerId);
		int unlocked = (int) achievements.countByPlayerId(playerId);
		return profile.map(p -> ProgressViews.Profile.of(p.getXp(), unlocked, p.spins(), p.getBestWinStreak(),
				p.getBestCashout())).orElseGet(ProgressViews.Profile::empty);
	}

	/** Все достижения по порядку: открытые с датой и наградой, остальные — что нужно сделать. */
	public List<ProgressViews.Entry> catalog(String playerId) {
		Map<String, PlayerAchievement> mine = new HashMap<>();
		achievements.findByPlayerIdOrderByUnlockedAtAsc(playerId).forEach(a -> mine.put(a.getCode(), a));
		List<ProgressViews.Entry> entries = new ArrayList<>();
		for (Achievement a : Achievement.values()) {
			PlayerAchievement record = mine.get(a.name());
			entries.add(new ProgressViews.Entry(a.name(), a.group(), a.icon(), a.title(), a.description(),
					a.rewardPercent(), record != null,
					record == null ? null : record.getUnlockedAt().toEpochMilli(),
					record == null ? null : record.getRewardName(),
					record == null ? null : record.getRewardPrice()));
		}
		return entries;
	}

	// ------------------------------------------------------------------ внутреннее

	private PlayerProfile profile(String playerId) {
		return profiles.findById(playerId).orElseGet(() -> profiles.save(new PlayerProfile(playerId)));
	}

	private void checkSpins(GameRun run, PlayerProfile profile) {
		if (profile.spins() >= SPINS_FOR_REGULAR) {
			unlock(run, Achievement.REGULAR);
		}
	}

	/**
	 * Открывает достижение, если оно ещё не открыто, и кладёт награду в инвентарь активного забега.
	 *
	 * @return true, если в инвентарь добавлен скин
	 */
	private boolean unlock(GameRun run, Achievement achievement) {
		String playerId = run.getPlayerId();
		if (achievements.existsByPlayerIdAndCode(playerId, achievement.name())) {
			return false;
		}
		PlayerAchievement record = achievements.save(new PlayerAchievement(playerId, achievement, run.getId()));
		profile(playerId).addXp(XP_ACHIEVEMENT);
		if (!run.isActive() || achievement.rewardShare().signum() == 0) {
			return false;
		}
		BigDecimal value = run.getStartWorth().multiply(achievement.rewardShare()).setScale(2, RoundingMode.DOWN);
		Optional<MarketItem> skin = kits.prize(markets.of(run.getSteamGame()), value, random);
		if (skin.isEmpty()) {
			return false;
		}
		MarketItem prize = skin.get();
		items.save(new InventoryItem(run.getId(), prize.name(), prize.meta().image(), prize.meta().rarityColor(),
				prize.price(), ItemOrigin.REWARD));
		record.reward(prize.name(), prize.meta().image(), prize.price());
		return true;
	}
}
