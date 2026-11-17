package dev.fantik.game;

import java.util.Map;

/**
 * Рыночное имя предмета, разобранное на части для карточки:
 * {@code "★ StatTrak™ Karambit | Doppler (Factory New)"} -> Karambit / Doppler / FN / StatTrak.
 * Работает и для не-скинов из инвентаря Steam (кейсы, наклейки) — у них просто нет износа.
 */
public record SkinName(String title, String subtitle, String wear, boolean stattrak, boolean souvenir) {

	private static final Map<String, String> WEAR_CODES = Map.of(
			"Factory New", "FN",
			"Minimal Wear", "MW",
			"Field-Tested", "FT",
			"Well-Worn", "WW",
			"Battle-Scarred", "BS");

	public static SkinName parse(String marketHashName) {
		String rest = marketHashName.trim();
		boolean star = rest.startsWith("★");
		if (star) {
			rest = rest.substring(1).trim();
		}
		boolean stattrak = rest.startsWith("StatTrak™ ");
		if (stattrak) {
			rest = rest.substring("StatTrak™ ".length());
		}
		boolean souvenir = rest.startsWith("Souvenir ") && rest.contains(" | ");
		if (souvenir) {
			rest = rest.substring("Souvenir ".length());
		}
		String wear = null;
		if (rest.endsWith(")")) {
			int open = rest.lastIndexOf(" (");
			if (open > 0) {
				String code = WEAR_CODES.get(rest.substring(open + 2, rest.length() - 1));
				if (code != null) {
					wear = code;
					rest = rest.substring(0, open);
				}
			}
		}
		int separator = rest.indexOf(" | ");
		String title = separator < 0 ? rest : rest.substring(0, separator);
		String subtitle = separator < 0 ? (star ? "Vanilla" : "") : rest.substring(separator + 3);
		return new SkinName(star ? "★ " + title : title, subtitle, wear, stattrak, souvenir);
	}
}
