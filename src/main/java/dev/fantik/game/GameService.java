package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import dev.fantik.config.FantikProperties;
import dev.fantik.game.RunLedger.Stake;
import dev.fantik.game.SkinKitGenerator.Kit;
import dev.fantik.game.dto.BuyResult;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.RunView;
import dev.fantik.game.dto.SplitResult;
import dev.fantik.game.dto.TargetView;
import dev.fantik.game.dto.UpgradeRequest;
import dev.fantik.game.dto.UpgradeResult;
import dev.fantik.game.model.GameMode;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.InventoryItem;
import dev.fantik.game.model.ItemOrigin;
import dev.fantik.game.model.UpgradeRecord;
import dev.fantik.game.repo.GameRunRepository;
import dev.fantik.game.repo.UpgradeRecordRepository;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.SkinMeta;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import dev.fantik.steam.SteamInventoryClient.SteamInventory;
import dev.fantik.steam.SteamInventoryClient.SteamItem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Правила игры: старт забега и всё, что можно делать с инвентарём, — апгрейд, продажа, покупка,
 * дробление. Капитал игрока = баланс + инвентарь по текущим рыночным ценам; забег выигран, когда
 * капитал дошёл до цели, и проигран, когда не осталось ни цента. Цены и шансы считает только
 * сервер — браузер присылает лишь выбор игрока.
 */
@Service
public class GameService {

	private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

	/** Допустимое расхождение между шансом, который видел игрок, и реальным: 2% от шанса, но не меньше 0.05 п.п. */
	private static final BigDecimal DRIFT_RELATIVE = new BigDecimal("0.02");
	private static final BigDecimal DRIFT_ABSOLUTE = new BigDecimal("0.0005");

	private final GameRunRepository runs;
	private final UpgradeRecordRepository upgrades;
	private final RunLedger ledger;
	private final SkinKitGenerator kits;
	private final AchievementService achievements;
	private final FantikProperties.Game rules;
	private final FantikProperties.Steam steamConfig;
	private final SecureRandom random = new SecureRandom();

	public GameService(GameRunRepository runs, UpgradeRecordRepository upgrades, RunLedger ledger,
			SkinKitGenerator kits, AchievementService achievements, FantikProperties properties) {
		this.runs = runs;
		this.upgrades = upgrades;
		this.ledger = ledger;
		this.kits = kits;
		this.achievements = achievements;
		this.rules = properties.game();
		this.steamConfig = properties.steam();
	}

	// ------------------------------------------------------------------ старт забега

	/** Новый забег-рогалик на скинах CS2. */
	@Transactional
	public void startRoguelike(String playerId, String difficultyId, BigDecimal goal) {
		startRoguelike(playerId, SteamGame.CS2, difficultyId, goal);
	}

	/** Новый забег-рогалик: случайный набор предметов игры на сумму бюджета выбранной сложности. */
	@Transactional
	public void startRoguelike(String playerId, SteamGame game, String difficultyId, BigDecimal goal) {
		FantikProperties.Difficulty difficulty = rules.difficulty(difficultyId)
				.orElseThrow(() -> new GameException("BAD_DIFFICULTY", "Неизвестная сложность"));
		BigDecimal budget = difficulty.startBudget().setScale(2, RoundingMode.DOWN);
		BigDecimal checkedGoal = checkGoal(goal, budget);
		ledger.requireMarket(game);

		Kit kit = kits.starter(ledger.market(game), budget, random);
		if (kit.items().isEmpty()) {
			throw new GameException("MARKET_NOT_READY", "Не получилось собрать стартовый набор — попробуй ещё раз");
		}
		ledger.abandonActive(playerId);
		GameRun run = runs.save(new GameRun(playerId, game, GameMode.ROGUELIKE, difficulty.id(), checkedGoal,
				budget, kit.leftover(), difficulty.houseEdge()));
		List<InventoryItem> starter = new ArrayList<>();
		for (MarketItem item : kit.items()) {
			starter.add(RunLedger.newItem(run, item, ItemOrigin.STARTER));
		}
		ledger.grantAll(starter);
		achievements.onRunStarted(run);
	}

	/**
	 * Новый забег с виртуальными копиями предметов из инвентаря Steam. Самые дорогие предметы
	 * попадают в инвентарь поштучно, мелочь сверх лимита сразу превращается в баланс.
	 *
	 * @param goalMultiplier во сколько раз нужно вырастить стоимость инвентаря: заранее она неизвестна,
	 *                       поэтому цель в долларах здесь не выбирают
	 */
	@Transactional
	public void startSteam(String playerId, SteamInventory inventory, BigDecimal goalMultiplier) {
		BigDecimal multiplier = rules.steamGoalMultipliers().stream()
				.filter(m -> goalMultiplier != null && m.compareTo(goalMultiplier) == 0)
				.findFirst()
				.orElseThrow(() -> new GameException("BAD_GOAL", "Такой цели нет в списке"));
		SteamGame game = inventory.game();
		ledger.requireMarket(game);
		MarketService market = ledger.market(game);
		record Priced(SteamItem item, BigDecimal price) {
		}
		List<Priced> priced = inventory.items().stream()
				.flatMap(item -> market.quote(item.marketHashName()).map(q -> new Priced(item, q.price())).stream())
				.sorted(Comparator.comparing(Priced::price).reversed())
				.toList();
		if (priced.isEmpty()) {
			throw new GameException("STEAM_EMPTY", "В этом инвентаре нет предметов " + game.title()
					+ " с рыночной ценой");
		}
		int keep = Math.min(steamConfig.maxItems(), priced.size());
		BigDecimal change = priced.subList(keep, priced.size()).stream()
				.map(Priced::price).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal worth = priced.stream().map(Priced::price).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal goal = worth.multiply(multiplier).setScale(2, RoundingMode.UP);

		ledger.abandonActive(playerId);
		GameRun run = new GameRun(playerId, game, GameMode.STEAM, null, goal, worth, change,
				rules.steamHouseEdge());
		run.linkSteamProfile(inventory.steamId(), inventory.profileName());
		runs.save(run);
		List<InventoryItem> imported = new ArrayList<>();
		for (Priced p : priced.subList(0, keep)) {
			Optional<SkinMeta> meta = market.find(p.item().marketHashName()).map(MarketItem::meta);
			String image = p.item().image() != null ? p.item().image() : meta.map(SkinMeta::image).orElse(null);
			String color = p.item().rarityColor() != null ? p.item().rarityColor()
					: meta.map(SkinMeta::rarityColor).orElse(null);
			imported.add(new InventoryItem(run.getId(), p.item().marketHashName(), image, color, p.price(),
					ItemOrigin.STEAM));
		}
		ledger.grantAll(imported);
		achievements.onRunStarted(run);
	}

	// ------------------------------------------------------------------ чтение

	/** Текущий забег игрока, а если активного нет — последний завершённый (для экрана итогов). */
	@Transactional
	public Optional<GameStateView> state(String playerId) {
		return ledger.current(playerId).map(ledger::settle);
	}

	/** Сводка по текущему (или последнему) забегу для серверных страниц; уведомления не трогает. */
	@Transactional
	public Optional<RunView> overview(String playerId) {
		return ledger.current(playerId).map(run -> ledger.settle(run, false).run());
	}

	/** Игра последнего забега игрока — её стартовая страница предлагает по умолчанию. */
	@Transactional(readOnly = true)
	public SteamGame lastGame(String playerId) {
		return runs.findFirstByPlayerIdOrderByIdDesc(playerId).map(GameRun::getSteamGame).orElse(SteamGame.CS2);
	}

	@Transactional(readOnly = true)
	public List<RunView> history(String playerId) {
		return runs.findTop50ByPlayerIdOrderByIdDesc(playerId).stream()
				.map(run -> ledger.toRunView(run, run.getLastWorth().subtract(run.getBalance()).max(BigDecimal.ZERO),
						run.getLastWorth(), BigDecimal.ZERO))
				.toList();
	}

	public List<FantikProperties.Difficulty> difficulties() {
		return rules.difficulties();
	}

	public List<BigDecimal> goals() {
		return rules.goals();
	}

	public List<BigDecimal> steamGoalMultipliers() {
		return rules.steamGoalMultipliers();
	}

	public BigDecimal steamHouseEdge() {
		return rules.steamHouseEdge();
	}

	// ------------------------------------------------------------------ действия

	@Transactional
	public UpgradeResult upgrade(String playerId, UpgradeRequest request) {
		GameRun run = ledger.requireActive(playerId);
		Stake stake = ledger.collectStake(run, request.itemIds(), request.balanceAmount());

		MarketItem target = ledger.market(run).find(request.target())
				.orElseThrow(() -> new GameException("TARGET_GONE", "Этот скин пропал с рынка — выбери другой"));
		BigDecimal chance = UpgradeMath.chance(stake.total(), target.price(), run.getHouseEdge());
		if (chance.compareTo(rules.maxChance()) > 0) {
			throw new GameException("CHANCE_TOO_HIGH",
					"Шанс выше " + percent(rules.maxChance()) + "% — выбери цель подороже");
		}
		if (chance.compareTo(rules.minChance()) < 0) {
			throw new GameException("CHANCE_TOO_LOW",
					"Шанс ниже " + percent(rules.minChance()) + "% — выбери цель подешевле или добавь в ставку");
		}
		if (request.expectedChance() != null && drifted(chance, request.expectedChance())) {
			throw new GameException("PRICE_CHANGED", "Цены только что обновились — проверь шанс и крути ещё раз");
		}

		BigDecimal roll = UpgradeMath.roll(random.nextInt(UpgradeMath.ROLL_BOUND));
		boolean win = UpgradeMath.isWin(roll, chance);

		ledger.burn(run, stake);
		Long wonItemId = win ? ledger.grant(run, target, ItemOrigin.UPGRADE).getId() : null;
		run.recordUpgrade(win);
		upgrades.save(new UpgradeRecord(run.getId(), stake.total(), stake.label(), target.name(),
				target.meta().image(), target.meta().rarityColor(), target.price(), chance, roll, win));
		achievements.onUpgrade(run, chance, win);

		return new UpgradeResult(win, roll, chance, stake.total(), TargetView.of(target), wonItemId,
				ledger.settle(run));
	}

	/** Продать предметы по текущей цене: капитал не меняется, зато появляется баланс для точной ставки. */
	@Transactional
	public GameStateView sell(String playerId, List<Long> itemIds) {
		GameRun run = ledger.requireActive(playerId);
		List<InventoryItem> sold = ledger.ownedItems(run, itemIds);
		BigDecimal proceeds = ledger.valueOf(run, sold);
		ledger.remove(sold);
		run.credit(proceeds);
		return ledger.settle(run);
	}

	/**
	 * Купить скин с баланса по текущей цене — без рулетки и без комиссии, капитал не меняется.
	 *
	 * @param expectedPrice цена, которую видел игрок; если скин с тех пор подорожал, покупка не проходит
	 */
	@Transactional
	public BuyResult buy(String playerId, String target, BigDecimal expectedPrice) {
		GameRun run = ledger.requireActive(playerId);
		MarketItem item = ledger.market(run).find(target)
				.orElseThrow(() -> new GameException("TARGET_GONE", "Этот скин пропал с рынка — выбери другой"));
		if (expectedPrice != null && item.price().compareTo(expectedPrice) > 0) {
			throw new GameException("PRICE_CHANGED",
					"Скин только что подорожал до $" + item.price().toPlainString() + " — проверь цену и купи ещё раз");
		}
		if (item.price().compareTo(run.getBalance()) > 0) {
			throw new GameException("NOT_ENOUGH_BALANCE", "На балансе не хватает $"
					+ item.price().subtract(run.getBalance()).toPlainString() + ". Продай что-нибудь из инвентаря");
		}
		ledger.requireRoom(run, 1);
		run.debit(item.price());
		Long itemId = ledger.grant(run, item, ItemOrigin.BOUGHT).getId();
		achievements.onBuy(run);
		return new BuyResult(itemId, item.price(), ledger.settle(run));
	}

	/**
	 * Раздробить скины: каждый обменивается на {@code parts} случайных скинов примерно равной цены
	 * (не дороже цена / parts за штуку). Обмен идёт по текущим ценам без комиссии, недобранная
	 * скинами разница падает на баланс — капитал не меняется, зато один дорогой скин превращается
	 * в несколько ставок поменьше.
	 */
	@Transactional
	public SplitResult split(String playerId, List<Long> itemIds, int parts) {
		GameRun run = ledger.requireActive(playerId);
		if (!rules.splitParts().contains(parts)) {
			throw new GameException("BAD_SPLIT", "На столько частей дробить нельзя");
		}
		ledger.requireMarket(run.getSteamGame());
		MarketService market = ledger.market(run);
		List<InventoryItem> sources = ledger.ownedItems(run, itemIds);
		ledger.requireRoom(run, (long) sources.size() * (parts - 1));

		List<InventoryItem> pieces = new ArrayList<>();
		BigDecimal change = BigDecimal.ZERO;
		for (InventoryItem source : sources) {
			BigDecimal price = ledger.quoteOf(run, source).price();
			BigDecimal piecePrice = price.divide(BigDecimal.valueOf(parts), 2, RoundingMode.DOWN);
			if (piecePrice.compareTo(rules.splitMinPiece()) < 0) {
				SkinName name = SkinName.parse(source.getMarketHashName());
				String label = name.subtitle().isEmpty() ? name.title() : name.title() + " | " + name.subtitle();
				throw new GameException("TOO_CHEAP_TO_SPLIT", label + " слишком дешёвый, чтобы делить его на " + parts);
			}
			Kit kit = kits.equalParts(market, price, parts, Set.of(source.getMarketHashName()), random);
			for (MarketItem piece : kit.items()) {
				pieces.add(RunLedger.newItem(run, piece, ItemOrigin.SPLIT));
			}
			change = change.add(kit.leftover());
		}
		ledger.remove(sources);
		List<Long> newIds = ledger.grantAll(pieces).stream().map(InventoryItem::getId).toList();
		run.credit(change);
		achievements.onSplit(run, parts);
		return new SplitResult(newIds, change, ledger.settle(run));
	}

	/** Сдаться: текущий забег уходит в историю. */
	@Transactional
	public void abandon(String playerId) {
		ledger.abandonActive(playerId);
	}

	// ------------------------------------------------------------------ внутреннее

	private BigDecimal checkGoal(BigDecimal goal, BigDecimal startWorth) {
		BigDecimal checked = rules.goals().stream()
				.filter(g -> goal != null && g.compareTo(goal) == 0)
				.findFirst()
				.orElseThrow(() -> new GameException("BAD_GOAL", "Такой цели нет в списке"));
		if (startWorth.compareTo(checked) >= 0) {
			throw new GameException("GOAL_TOO_LOW",
					"Эта цель не больше стартового бюджета — выбери цель повыше");
		}
		return checked;
	}

	private static boolean drifted(BigDecimal actual, BigDecimal expected) {
		BigDecimal allowed = expected.abs().multiply(DRIFT_RELATIVE).max(DRIFT_ABSOLUTE);
		return actual.subtract(expected).abs().compareTo(allowed) > 0;
	}

	private static String percent(BigDecimal fraction) {
		return fraction.multiply(HUNDRED).stripTrailingZeros().toPlainString();
	}
}
