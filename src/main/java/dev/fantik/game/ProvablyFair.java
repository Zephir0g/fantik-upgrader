package dev.fantik.game;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Доказуемо честная точка падения ракеты — та же схема, что у настоящих крешей.
 *
 * <ol>
 * <li>До ставки сервер показывает SHA-256 от своего секретного сида: дальше подменить сид незаметно нельзя.</li>
 * <li>Игрок добавляет свой сид (его генерирует браузер), раунды нумеруются.</li>
 * <li>Точка падения = функция от HMAC-SHA256(сид сервера, "сид игрока:номер").</li>
 * <li>После раунда сервер раскрывает сид — браузер сам пересчитывает хэш и множитель.</li>
 * </ol>
 *
 * <p>Арифметика целочисленная, чтобы браузер (BigInt) получал тот же результат до цента:
 * берутся первые 52 бита HMAC — число h от 0 до 2^52; множитель в центах =
 * floor((1 − комиссия) · 100 · 2^52 / (2^52 − h)). Отсюда P(множитель ≥ m) = (1 − комиссия) / m.
 */
public final class ProvablyFair {

	private static final BigInteger TWO_POW_52 = BigInteger.ONE.shiftLeft(52);
	private static final HexFormat HEX = HexFormat.of();

	private ProvablyFair() {
	}

	public static String newSeed(SecureRandom random) {
		byte[] bytes = new byte[32];
		random.nextBytes(bytes);
		return HEX.formatHex(bytes);
	}

	/** SHA-256 от строки сида (UTF-8) в hex — так его считает и браузер. */
	public static String sha256Hex(String value) {
		try {
			return HEX.formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	public static String hmacSha256Hex(String key, String message) {
		try {
			Mac mac = Mac.getInstance("HmacSHA256");
			mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
			return HEX.formatHex(mac.doFinal(message.getBytes(StandardCharsets.UTF_8)));
		}
		catch (GeneralSecurityException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Сообщение для HMAC — его же показывает страница проверки. */
	public static String message(String clientSeed, long nonce) {
		return clientSeed + ":" + nonce;
	}

	public static BigDecimal crashPoint(String serverSeed, String clientSeed, long nonce, BigDecimal houseEdge,
			BigDecimal maxMultiplier) {
		String hmac = hmacSha256Hex(serverSeed, message(clientSeed, nonce));
		BigInteger h = new BigInteger(hmac.substring(0, 13), 16);
		BigInteger basis = BigInteger.valueOf(BigDecimal.ONE.subtract(houseEdge).movePointRight(4)
				.setScale(0, RoundingMode.DOWN).longValueExact());
		BigInteger cents = basis.multiply(TWO_POW_52)
				.divide(TWO_POW_52.subtract(h).multiply(BigInteger.valueOf(100)));
		return new BigDecimal(cents, 2).max(BigDecimal.ONE).min(maxMultiplier).setScale(2, RoundingMode.DOWN);
	}
}
