package dev.fantik.game.model;

public enum GameMode {

	/** Случайный стартовый набор, проиграл всё — забег окончен. */
	ROGUELIKE("Рогалик"),

	/** Виртуальные копии предметов из настоящего инвентаря Steam. */
	STEAM("Свой инвентарь");

	private final String title;

	GameMode(String title) {
		this.title = title;
	}

	public String title() {
		return title;
	}
}
