package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

import dev.fantik.config.FantikProperties;
import dev.fantik.game.dto.GameStateView;
import dev.fantik.game.dto.ItemView;
import dev.fantik.game.dto.RunView;
import dev.fantik.game.dto.UpgradeView;
import dev.fantik.game.model.GameRun;
import dev.fantik.game.model.InventoryItem;
import dev.fantik.game.model.ItemOrigin;
import dev.fantik.game.model.RunStatus;
import dev.fantik.game.repo.GameRunRepository;
import dev.fantik.game.repo.InventoryItemRepository;
import dev.fantik.game.repo.UpgradeRecordRepository;
import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import dev.fantik.market.Markets;
import dev.fantik.market.PriceService;
import dev.fantik.market.SteamGame;
import dev.fantik.progress.AchievementService;
import org.springframework.stereotype.Component;

/**
 * Учёт забега, общий для всех игр внутри него (апгрейд, креш): кто чем владеет, сколько это стоит
 * по живым ценам, из чего собрана ставка, выигран ли забег. Своих транзакций не открывает —
 * работает в транзакции вызывающего сервиса.
 */
@Component
class RunLedger {

	/** Собранная, но ещё не списанная ставка. */
	record Stake(List<InventoryItem> items, BigDecimal fromBalance, BigDecimal total, String label) {
	}

	private static final BigDecimal CENT = new BigDecimal("0.01");

	private final GameRunRepository runs;
	private final InventoryItemRepository items;
	private final UpgradeRecordRepository upgrades;
	private final Markets markets;
	private final CrashEngine crash;
	private final AchievementService achievements;
	private final FantikProperties.Game rules;

	RunLedger(GameRunRepository runs, InventoryItemRepository items, UpgradeRecordRepository upgrades,
			Markets markets, CrashEngine crash, AchievementService achievements, FantikProperties properties) {
		this.runs = runs;
		this.items = items;
		this.upgrades = upgrades;
		this.markets = markets;
		this.crash = crash;
		this.achievements = achievements;
		this.rules = properties.game();
	}

	// ------------------------------------------------------------------ забеги

	/**
	 * Активный забег игрока с блокировкой строки до конца транзакции: два одновременных запроса
	 * (двойной клик, вторая вкладка) не смогут потратить одну ставку дважды.
	 */
	Optional<GameRun> lockActive(String playerId) {
		return runs.lockByPlayerAndStatus(playerId, RunStatus.ACTIVE).stream().findFirst();
	}

	GameRun requireActive(String playerId) {
		return lockActive(playerId)
				.orElseThrow(() -> new GameException("NO_ACTIVE_RUN", "Забег уже закончен — начни новый"));
	}

	/** Активный забег, а если его нет — последний завершённый (для экрана итогов). */
	Optional<GameRun> current(String playerId) {
		Optional<GameRun> active = lockActive(playerId);
		return active.isPresent() ? active : runs.findFirstByPlayerIdOrderByIdDesc(playerId);
	}

	void abandonActive(String playerId) {
		lockActive(playerId).ifPresent(run -> {
			crash.forfeit(run); // ракета в воздухе — ставка сгорает вместе с забегом
			settle(run, false); // фиксирует итоговый капитал; заодно забег может оказаться уже выигранным
			if (run.isActive()) {
				run.finish(RunStatus.ABANDONED);
			}
		});
	}

	/** Рынок игры, предметами которой идёт забег. */
	MarketService market(GameRun run) {
		return markets.of(run.getSteamGame());
	}

	MarketService market(SteamGame game) {
		return markets.of(game);
	}

	void requireMarket(SteamGame game) {
		if (!markets.of(game).isReady()) {
			throw new GameException("MARKET_NOT_READY",
					"Цены ещё загружаются — подожди несколько секунд и попробуй снова");
		}
	}

	// ------------------------------------------------------------------ предметы и ставки

	/** Предметы забега по идентификаторам; ошибка, если хоть одного уже нет. */
	List<InventoryItem> ownedItems(GameRun run, List<Long> ids) {
		List<Long> distinct = ids == null ? List.of() : ids.stream().distinct().toList();
		if (distinct.isEmpty()) {
			return List.of();
		}
		List<InventoryItem> found = items.findByRunIdAndIdIn(run.getId(), distinct);
		if (found.size() != distinct.size()) {
			throw new GameException("ITEM_GONE", "Части предметов уже нет в инвентаре");
		}
		return found;
	}

	/** Живая цена предмета; если рынок его больше не знает — цена, по которой он был получен. */
	PriceService.Quote quoteOf(GameRun run, InventoryItem item) {
		return market(run).quote(item.getMarketHashName())
				.orElseGet(() -> new PriceService.Quote(item.getAcquiredPrice(), null));
	}

	BigDecimal valueOf(GameRun run, List<InventoryItem> owned) {
		return owned.stream().map(item -> quoteOf(run, item).price()).reduce(BigDecimal.ZERO, BigDecimal::add);
	}

	/** Проверяет и оценивает ставку из предметов и части баланса. Ничего не списывает. */
	Stake collectStake(GameRun run, List<Long> itemIds, BigDecimal balanceAmount) {
		List<InventoryItem> stakeItems = ownedItems(run, itemIds);
		if (stakeItems.size() > rules.maxStakeItems()) {
			throw new GameException("TOO_MANY_ITEMS",
					"В одну ставку помещается не больше " + rules.maxStakeItems() + " предметов");
		}
		BigDecimal fromBalance = balanceAmount == null ? BigDecimal.ZERO
				: balanceAmount.setScale(2, RoundingMode.DOWN);
		if (fromBalance.signum() < 0 || fromBalance.compareTo(run.getBalance()) > 0) {
			throw new GameException("NOT_ENOUGH_BALANCE", "На балансе нет такой суммы");
		}
		BigDecimal total = fromBalance.add(valueOf(run, stakeItems));
		if (total.compareTo(CENT) < 0) {
			throw new GameException("EMPTY_STAKE", "Сначала выбери, что ставишь");
		}
		return new Stake(stakeItems, fromBalance, total, describe(stakeItems, fromBalance));
	}

	/** Списывает ставку: предметы исчезают из инвентаря, сумма уходит с баланса. */
	void burn(GameRun run, Stake stake) {
		items.deleteAll(stake.items());
		run.debit(stake.fromBalance());
	}

	void remove(List<InventoryItem> gone) {
		items.deleteAll(gone);
	}

	InventoryItem grant(GameRun run, MarketItem item, ItemOrigin origin) {
		return items.save(newItem(run, item, origin));
	}

	List<InventoryItem> grantAll(List<InventoryItem> fresh) {
		return items.saveAll(fresh);
	}

	static InventoryItem newItem(GameRun run, MarketItem item, ItemOrigin origin) {
		return new InventoryItem(run.getId(), item.name(), item.meta().image(), item.meta().rarityColor(),
				item.price(), origin);
	}

	/** Не даёт инвентарю разрастись сверх лимита. */
	void requireRoom(GameRun run, long extraItems) {
		if (items.countByRunId(run.getId()) + extraItems > rules.maxInventoryItems()) {
			throw new GameException("INVENTORY_FULL", "В инвентаре не хватит места: максимум "
					+ rules.maxInventoryItems() + " предметов. Продай мелочь на баланс");
		}
	}

	// ------------------------------------------------------------------ состояние

	/**
	 * Пересчитывает капитал по живым ценам, обновляет рекорд и при необходимости завершает забег.
	 * Капитал = баланс + инвентарь + ставка, которая сейчас летит в "Креше". Так как цены плавают,
	 * цель можно взять и просто на росте рынка.
	 */
	GameStateView settle(GameRun run) {
		return settle(run, true);
	}

	/**
	 * @param notify отдать в ответе свежие достижения и пометить их показанными. Серверные страницы
	 *               передают false, иначе уведомления пропадут раньше, чем их покажет JS.
	 */
	GameStateView settle(GameRun run, boolean notify) {
		crash.settleIfOver(run);
		List<InventoryItem> owned = items.findByRunId(run.getId());
		if (run.isActive() && achievements.onInventory(run, owned)) {
			owned = items.findByRunId(run.getId()); // за нож или перчатки пришла награда
		}
		MarketService market = market(run);
		List<ItemView> inventory = owned.stream()
				.map(item -> toItemView(market, item))
				.sorted(Comparator.comparing(ItemView::price).reversed().thenComparing(ItemView::id))
				.toList();
		BigDecimal inventoryValue = inventory.stream().map(ItemView::price).reduce(BigDecimal.ZERO, BigDecimal::add);
		BigDecimal inPlay = crash.inPlay(run.getId());
		BigDecimal netWorth = run.getLastWorth();
		if (run.isActive()) {
			netWorth = run.getBalance().add(inventoryValue).add(inPlay);
			run.observeWorth(netWorth);
			// Пока ракета в воздухе, итог не подводим: ставка может и сгореть, и вырасти
			if (inPlay.signum() == 0) {
				if (netWorth.compareTo(run.getGoal()) >= 0) {
					run.finish(RunStatus.WON);
				}
				else if (netWorth.compareTo(CENT) < 0) {
					run.finish(RunStatus.BUSTED);
				}
			}
		}
		if (!run.isActive()) {
			achievements.onRunFinished(run);
		}
		List<UpgradeView> history = upgrades.findTop30ByRunIdOrderByIdDesc(run.getId()).stream()
				.map(UpgradeView::of)
				.toList();
		return new GameStateView(toRunView(run, inventoryValue, netWorth, inPlay), inventory, history,
				new GameStateView.Rules(rules.minChance(), rules.maxChance(), rules.maxStakeItems(),
						rules.splitParts(), rules.splitMinPiece()),
				market.feed(), crash.current(run).orElse(null), achievements.profileView(run.getPlayerId()),
				notify ? achievements.drainUnseen(run.getPlayerId()) : List.of());
	}

	RunView toRunView(GameRun run, BigDecimal inventoryValue, BigDecimal netWorth, BigDecimal inPlay) {
		String difficultyTitle = run.getDifficulty() == null ? null
				: rules.difficulty(run.getDifficulty()).map(FantikProperties.Difficulty::title)
						.orElse(run.getDifficulty());
		return new RunView(run.getId(), run.getMode().name(), run.getMode().title(), difficultyTitle,
				run.getStatus().name(), run.getStatus().title(), run.isActive(), run.getGoal(), run.getStartWorth(),
				run.getBalance(), inventoryValue, inPlay, netWorth, run.getPeakWorth(), run.getHouseEdge(),
				run.getUpgrades(), run.getWins(), run.getSteamName(), run.getStartedAt().toEpochMilli(),
				run.getFinishedAt() == null ? null : run.getFinishedAt().toEpochMilli(), run.getSteamGame().code(),
				run.getSteamGame().title());
	}

	private static ItemView toItemView(MarketService market, InventoryItem item) {
		SkinName parsed = SkinName.parse(item.getMarketHashName());
		PriceService.Quote quote = market.quote(item.getMarketHashName())
				.orElseGet(() -> new PriceService.Quote(item.getAcquiredPrice(), null));
		// У косметики Dota 2 нет второй части имени — вместо неё карточка показывает редкость
		String subtitle = parsed.subtitle().isEmpty()
				? market.find(item.getMarketHashName()).map(found -> found.meta().rarity()).orElse("")
				: parsed.subtitle();
		return new ItemView(item.getId(), item.getMarketHashName(), parsed.title(), subtitle, parsed.wear(),
				parsed.stattrak(), parsed.souvenir(), item.getImageUrl(), item.getRarityColor(), quote.price(),
				quote.previous(), item.getAcquiredPrice(), item.getOrigin().name());
	}

	private static String describe(List<InventoryItem> stakeItems, BigDecimal fromBalance) {
		StringBuilder label = new StringBuilder();
		if (!stakeItems.isEmpty()) {
			InventoryItem priciest = stakeItems.stream()
					.max(Comparator.comparing(InventoryItem::getAcquiredPrice)).orElseThrow();
			SkinName name = SkinName.parse(priciest.getMarketHashName());
			label.append(name.title());
			if (!name.subtitle().isEmpty()) {
				label.append(" | ").append(name.subtitle());
			}
			if (stakeItems.size() > 1) {
				label.append(" + ещё ").append(stakeItems.size() - 1);
			}
		}
		if (fromBalance.signum() > 0) {
			label.append(label.isEmpty() ? "" : " + ").append('$').append(fromBalance.toPlainString())
					.append(" с баланса");
		}
		String text = label.toString();
		return text.length() > 300 ? text.substring(0, 300) : text;
	}
}
