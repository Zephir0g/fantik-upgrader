package dev.fantik.game.dto;

import java.math.BigDecimal;

import dev.fantik.game.SkinName;
import dev.fantik.game.model.UpgradeRecord;

/** Строка истории апгрейдов. */
public record UpgradeView(
		Long id,
		long atMs,
		boolean success,
		BigDecimal stake,
		String stakeLabel,
		String targetName,
		String targetTitle,
		String targetSubtitle,
		String targetWear,
		String targetImage,
		String targetRarityColor,
		BigDecimal targetPrice,
		BigDecimal chance,
		BigDecimal roll) {

	public static UpgradeView of(UpgradeRecord record) {
		SkinName parsed = SkinName.parse(record.getTargetName());
		return new UpgradeView(record.getId(), record.getCreatedAt().toEpochMilli(), record.isSuccess(),
				record.getStake(), record.getStakeLabel(), record.getTargetName(), parsed.title(), parsed.subtitle(),
				parsed.wear(), record.getTargetImage(), record.getTargetRarityColor(), record.getTargetPrice(),
				record.getChance(), record.getRoll());
	}
}
