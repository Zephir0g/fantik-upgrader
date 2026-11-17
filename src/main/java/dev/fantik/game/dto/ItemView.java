package dev.fantik.game.dto;

import java.math.BigDecimal;

/** Предмет из инвентаря игрока с текущей рыночной ценой. */
public record ItemView(
		Long id,
		String name,
		String title,
		String subtitle,
		String wear,
		boolean stattrak,
		boolean souvenir,
		String image,
		String rarityColor,
		BigDecimal price,
		BigDecimal previousPrice,
		BigDecimal acquiredPrice,
		String origin) {
}
