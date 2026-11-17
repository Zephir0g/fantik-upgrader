package dev.fantik.market;

/** Статическое описание скина из справочника: без цены, она живёт в {@link PriceService}. */
public record SkinMeta(
		String marketHashName,
		String weapon,
		String pattern,
		String wear,
		String category,
		String rarity,
		String rarityColor,
		boolean stattrak,
		boolean souvenir,
		String image) {
}
