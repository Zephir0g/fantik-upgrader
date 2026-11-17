package dev.fantik.progress;

import java.math.BigDecimal;

/**
 * Достижения. Каждое открывается один раз на игрока (на все забеги). Награда — случайный скин на
 * {@code rewardShare} от стартового капитала текущего забега: так она одинаково ощутима и на $10,
 * и на $1000. Если активного забега нет (например, он только что выигран), остаётся только значок.
 */
public enum Achievement {

	// ---- апгрейдер ----
	FIRST_SPIN("upgrade", "🎰", "Первый прокрут", "Сделай первый апгрейд", "0.05"),
	FIRST_WIN("upgrade", "✨", "Зашло!", "Выиграй апгрейд", "0.05"),
	SNIPER("upgrade", "🎯", "Снайпер", "Выиграй апгрейд с шансом ниже 10%", "0.15"),
	MIRACLE("upgrade", "🌠", "Чудо", "Выиграй апгрейд с шансом ниже 2%", "0.30"),
	HOT_HAND("upgrade", "🔥", "Горячая рука", "Выиграй 3 апгрейда подряд", "0.10"),

	// ---- креш ----
	PILOT("crash", "🚀", "Пилот", "Забери выигрыш в креше", "0.05"),
	HIGH_FLYER("crash", "🛰️", "Высокий полёт", "Забери выигрыш на ×5 или выше", "0.15"),
	COSMONAUT("crash", "👨‍🚀", "Космонавт", "Забери выигрыш на ×20 или выше", "0.30"),
	LAUNCH_PAD("crash", "💥", "Взрыв на старте", "Ракета упала прямо на ×1.00", "0.03"),
	GREED("crash", "🤑", "Жадность", "Не забери выигрыш, хотя ракета долетела до ×10", "0.05"),

	// ---- инвентарь ----
	SPLITTER("inventory", "🔨", "Дробилка", "Раздроби скин на 10 частей", "0.05"),
	SHOPPER("inventory", "🛒", "Шопоголик", "Купи скин в магазине", "0.03"),
	KNIFE("inventory", "🔪", "Нож или аркана", "Получи нож в CS2 или аркану в Dota 2", "0.10"),
	GLOVES("inventory", "🧤", "Перчатки или Unusual", "Получи перчатки в CS2 или Unusual-предмет в Dota 2", "0.10"),
	REGULAR("inventory", "🎲", "Завсегдатай", "Сделай 50 прокрутов: апгрейды и полёты", "0.10"),

	// ---- забеги ----
	GOAL("run", "🏆", "Цель взята", "Выиграй забег", "0"),
	HARDCORE("run", "💀", "Хардкорщик", "Выиграй забег на сложности «Хардкор»", "0"),
	OWN_WAY("run", "🎮", "Свой путь", "Выиграй забег в режиме «Свой инвентарь»", "0"),
	BUST("run", "🪦", "Всё на зеро", "Проиграй забег вчистую", "0"),
	BOTH_GAMES("run", "🌗", "Два мира", "Начни забеги и в CS2, и в Dota 2", "0.05");

	private final String group;
	private final String icon;
	private final String title;
	private final String description;
	private final BigDecimal rewardShare;

	Achievement(String group, String icon, String title, String description, String rewardShare) {
		this.group = group;
		this.icon = icon;
		this.title = title;
		this.description = description;
		this.rewardShare = new BigDecimal(rewardShare);
	}

	public String group() {
		return group;
	}

	public String icon() {
		return icon;
	}

	public String title() {
		return title;
	}

	public String description() {
		return description;
	}

	public BigDecimal rewardShare() {
		return rewardShare;
	}

	/** Награда в процентах от стартового капитала, для подписи. */
	public int rewardPercent() {
		return rewardShare.movePointRight(2).intValue();
	}
}
