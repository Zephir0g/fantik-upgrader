package dev.fantik.account;

/** Ошибка входа или регистрации; текст показывается игроку как есть. */
public class AccountException extends RuntimeException {

	public AccountException(String message) {
		super(message);
	}
}
