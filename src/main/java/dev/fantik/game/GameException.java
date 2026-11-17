package dev.fantik.game;

/** Нарушение правил игры; {@code code} читает фронтенд, {@code message} показывается игроку. */
public class GameException extends RuntimeException {

	private final String code;

	public GameException(String code, String message) {
		super(message);
		this.code = code;
	}

	public String code() {
		return code;
	}
}
