package dev.fantik.game.model;

public enum RunStatus {

	ACTIVE("Идёт"),
	WON("Цель взята"),
	BUSTED("Всё проиграно"),
	ABANDONED("Брошен");

	private final String title;

	RunStatus(String title) {
		this.title = title;
	}

	public String title() {
		return title;
	}
}
