package dev.fantik.game;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;

import dev.fantik.market.MarketItem;
import dev.fantik.market.MarketService;
import org.springframework.stereotype.Component;

/**
 * Подбирает случайные предметы на заданную сумму по текущим ценам рынка игры: стартовый набор
 * "Рогалика", части при дроблении, приз креша и награды. Что не удалось добрать предметами,
 * возвращается сдачей — сумма набора и сдачи всегда равна исходной до цента.
 */
@Component
public class SkinKitGenerator {

	public record Kit(List<MarketItem> items, BigDecimal leftover) {
	}

	private static final BigDecimal CENT = new BigDecimal("0.01");

	/** Стартовый набор: 3–5 скинов разной цены на всю сумму бюджета. */
	public Kit starter(MarketService market, BigDecimal budget, Random random) {
		int pieces = 3 + random.nextInt(3);
		List<MarketItem> items = new ArrayList<>();
		Set<String> taken = new HashSet<>();
		BigDecimal remaining = budget;

		for (int i = 0; i < pieces && remaining.compareTo(CENT) > 0; i++) {
			boolean last = i == pieces - 1;
			// Не последний скин забирает 25–60% остатка, последний — весь остаток
			double share = last ? 1.0 : 0.25 + random.nextDouble() * 0.35;
			BigDecimal ceiling = remaining.multiply(BigDecimal.valueOf(share)).setScale(2, RoundingMode.DOWN);
			Optional<MarketItem> pick = pickBelow(market, ceiling, taken, random);
			if (pick.isPresent()) {
				items.add(pick.get());
				taken.add(pick.get().name());
				remaining = remaining.subtract(pick.get().price());
			}
		}
		return new Kit(items, remaining);
	}

	/**
	 * Дробление: {@code parts} скинов примерно равной цены, каждый не дороже {@code value / parts}.
	 *
	 * @param exclude рыночные имена, которые выдавать нельзя (сам дробимый скин)
	 */
	public Kit equalParts(MarketService market, BigDecimal value, int parts, Set<String> exclude, Random random) {
		BigDecimal ceiling = value.divide(BigDecimal.valueOf(parts), 2, RoundingMode.DOWN);
		List<MarketItem> items = new ArrayList<>();
		Set<String> taken = new HashSet<>(exclude);
		BigDecimal remaining = value;
		for (int i = 0; i < parts; i++) {
			Optional<MarketItem> pick = pickBelow(market, ceiling, taken, random);
			if (pick.isPresent()) {
				items.add(pick.get());
				taken.add(pick.get().name());
				remaining = remaining.subtract(pick.get().price());
			}
		}
		return new Kit(items, remaining);
	}

	/**
	 * Один скин на сумму выигрыша или награды: случайный среди стоящих 90–100% суммы, а если таких
	 * нет — самый дорогой из тех, что по карману. Пусто, если сумма меньше самого дешёвого скина.
	 */
	public Optional<MarketItem> prize(MarketService market, BigDecimal value, Random random) {
		if (value.compareTo(CENT) < 0) {
			return Optional.empty();
		}
		for (double floorShare : new double[] { 0.9, 0.75 }) {
			BigDecimal floor = value.multiply(BigDecimal.valueOf(floorShare)).setScale(2, RoundingMode.UP);
			Optional<MarketItem> pick = market.randomInRange(floor.max(CENT), value, random);
			if (pick.isPresent()) {
				return pick;
			}
		}
		return market.priciestAtMost(value);
	}

	/** Скин чуть дешевле потолка; коридор расширяется, если в узком никого нет. */
	private static Optional<MarketItem> pickBelow(MarketService market, BigDecimal ceiling, Set<String> taken,
			Random random) {
		if (ceiling.compareTo(CENT) < 0) {
			return Optional.empty();
		}
		for (double floorShare : new double[] { 0.85, 0.6, 0.0 }) {
			BigDecimal floor = ceiling.multiply(BigDecimal.valueOf(floorShare)).setScale(2, RoundingMode.DOWN);
			for (int attempt = 0; attempt < 8; attempt++) {
				Optional<MarketItem> pick = market.randomInRange(floor.max(CENT), ceiling, random);
				if (pick.isEmpty()) {
					break;
				}
				if (!taken.contains(pick.get().name())) {
					return pick;
				}
			}
		}
		return Optional.empty();
	}
}
