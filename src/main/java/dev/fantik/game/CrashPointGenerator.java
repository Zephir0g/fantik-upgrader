package dev.fantik.game;

import java.math.BigDecimal;

import dev.fantik.config.FantikProperties;
import org.springframework.stereotype.Component;

/** Считает, на каком множителе упадёт ракета. Отдельный бин, чтобы тесты могли задать исход. */
public interface CrashPointGenerator {

	BigDecimal crashPoint(BigDecimal houseEdge, String serverSeed, String clientSeed, long nonce);

	/** Настоящая формула: см. {@link ProvablyFair}. */
	@Component
	class Fair implements CrashPointGenerator {

		private final BigDecimal maxMultiplier;

		public Fair(FantikProperties properties) {
			this.maxMultiplier = properties.crash().maxMultiplier();
		}

		@Override
		public BigDecimal crashPoint(BigDecimal houseEdge, String serverSeed, String clientSeed, long nonce) {
			return ProvablyFair.crashPoint(serverSeed, clientSeed, nonce, houseEdge, maxMultiplier);
		}
	}
}
