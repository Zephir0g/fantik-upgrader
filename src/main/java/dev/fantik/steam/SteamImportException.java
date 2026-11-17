package dev.fantik.steam;

/** Инвентарь не удалось импортировать; сообщение уже готово для показа игроку. */
public class SteamImportException extends RuntimeException {

	public SteamImportException(String message) {
		super(message);
	}
}
