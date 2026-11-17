package dev.fantik.market;

/**
 * Игра Steam, чьими предметами идёт забег. У каждой свой рынок, справочник и прайс-листы; уровень,
 * достижения и аккаунт игрока общие.
 */
public enum SteamGame {

	CS2("cs2", 730, "CS2", "скинов CS2"),
	DOTA2("dota2", 570, "Dota 2", "предметов Dota 2");

	private final String code;
	private final int appId;
	private final String title;
	private final String itemsTitle;

	SteamGame(String code, int appId, String title, String itemsTitle) {
		this.code = code;
		this.appId = appId;
		this.title = title;
		this.itemsTitle = itemsTitle;
	}

	/** Короткий код для адресов и форм: cs2, dota2. */
	public String code() {
		return code;
	}

	/** Идентификатор приложения в Steam (730 — CS2, 570 — Dota 2). */
	public int appId() {
		return appId;
	}

	public String title() {
		return title;
	}

	/** «скинов CS2» / «предметов Dota 2» — для фраз вида «симулятор апгрейдера …». */
	public String itemsTitle() {
		return itemsTitle;
	}

	/** Игра по коду; неизвестный или пустой код — CS2 (так записаны забеги, созданные до Dota 2). */
	public static SteamGame fromCode(String code) {
		String wanted = code == null ? "" : code.trim();
		for (SteamGame game : values()) {
			if (game.code.equalsIgnoreCase(wanted) || game.name().equalsIgnoreCase(wanted)) {
				return game;
			}
		}
		return CS2;
	}
}
