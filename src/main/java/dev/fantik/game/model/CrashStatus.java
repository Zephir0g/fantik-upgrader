package dev.fantik.game.model;

/** Состояние раунда "Креша". */
public enum CrashStatus {
	/** Ракета летит, ставка в игре. */
	FLYING,
	/** Игрок (или автовывод) забрал выигрыш до падения. */
	CASHED,
	/** Ракета упала раньше — ставка сгорела. */
	CRASHED
}
