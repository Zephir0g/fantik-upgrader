package dev.fantik.game;

import java.math.BigDecimal;
import java.security.SecureRandom;

import dev.fantik.config.FantikProperties;
import org.springframework.stereotype.Component;

/** Выбирает, на каком множителе упадёт очередная ракета. Отдельный бин, чтобы тесты могли задать исход. */
public interface CrashPointGenerator {

	BigDecimal next(BigDecimal houseEdge);

	@Component
	class Secure implements CrashPointGenerator {

		private final SecureRandom random = new SecureRandom();
		private final BigDecimal maxMultiplier;

		public Secure(FantikProperties properties) {
			this.maxMultiplier = properties.crash().maxMultiplier();
		}

		@Override
		public BigDecimal next(BigDecimal houseEdge) {
			return CrashMath.crashPoint(random.nextInt(CrashMath.UNIFORM_BOUND), houseEdge, maxMultiplier);
		}
	}
}
