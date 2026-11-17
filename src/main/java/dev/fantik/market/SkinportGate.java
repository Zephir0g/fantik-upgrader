package dev.fantik.market;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Бан Skinport, общий для всех его прайс-листов: Skinport считает запросы по IP, поэтому 429 на
 * прайс-листе CS2 означает паузу и для Dota 2. Срок из {@code Retry-After} сохраняется в файл и
 * переживает перезапуск — каждый запрос во время бана его продлевает.
 */
public class SkinportGate {

	private static final Logger log = LoggerFactory.getLogger(SkinportGate.class);

	private final Path file;
	private Long blockedUntilMs;

	public SkinportGate(Path file) {
		this.file = file;
	}

	public synchronized long blockedUntil() {
		if (blockedUntilMs == null) {
			long stored = 0;
			try {
				if (Files.isRegularFile(file)) {
					stored = Long.parseLong(Files.readString(file).trim());
				}
			}
			catch (IOException | NumberFormatException e) {
				log.warn("Cannot read {}: {}", file, e.getMessage());
			}
			blockedUntilMs = stored;
		}
		return blockedUntilMs;
	}

	public synchronized void block(long untilMs) {
		blockedUntilMs = Math.max(untilMs, blockedUntil());
		try {
			Files.createDirectories(file.getParent());
			Files.writeString(file, Long.toString(blockedUntilMs));
		}
		catch (IOException e) {
			log.warn("Cannot save {}: {}", file, e.getMessage());
		}
	}
}
