package dev.fantik.game.dto;

import java.math.BigDecimal;

import dev.fantik.game.SkinName;
import dev.fantik.market.MarketItem;

/** Скин с витрины — возможная цель апгрейда. */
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
		return new TargetView(item.name(), parsed.title(), parsed.subtitle(), parsed.wear(), parsed.stattrak(),
				parsed.souvenir(), item.meta().image(), item.meta().rarityColor(), item.meta().category(),
				item.price(), item.previousPrice());
	}
}
