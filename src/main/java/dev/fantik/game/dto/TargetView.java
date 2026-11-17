package dev.fantik.game.dto;

import java.math.BigDecimal;

import dev.fantik.game.SkinName;
import dev.fantik.market.MarketItem;

/** Предмет с витрины — возможная цель апгрейда или покупка в магазине. */
public record TargetView(
		String name,
		String title,
		String subtitle,
		String wear,
		boolean stattrak,
		boolean souvenir,
		String image,
		String rarityColor,
		String category,
		BigDecimal price,
		BigDecimal previousPrice) {

	public static TargetView of(MarketItem item) {
		SkinName parsed = SkinName.parse(item.name());
		// У косметики Dota 2 второй части имени нет — вместо неё карточка показывает редкость
		String subtitle = parsed.subtitle().isEmpty() && item.meta().rarity() != null ? item.meta().rarity()
				: parsed.subtitle();
		return new TargetView(item.name(), parsed.title(), subtitle, parsed.wear(), parsed.stattrak(),
				parsed.souvenir(), item.meta().image(), item.meta().rarityColor(), item.meta().category(),
				item.price(), item.previousPrice());
	}
}
