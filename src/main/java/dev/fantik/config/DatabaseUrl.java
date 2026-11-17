package dev.fantik.config;

import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Внешняя база по одной строке подключения. Хостинги и облачные PostgreSQL (Neon, Render, Supabase)
 * выдают адрес вида {@code postgresql://user:password@host/db?sslmode=require}; Spring нужен JDBC-адрес
 * и отдельно логин с паролем. Если переменная окружения {@code DATABASE_URL} задана, приложение
 * работает с этой базой вместо локальной H2 — и прогресс игроков переживает перезапуски хостинга.
 */
public final class DatabaseUrl {

	public static final String VARIABLE = "DATABASE_URL";

	private DatabaseUrl() {
	}

	/** Перевод строки подключения в настройки Spring. */
	public static Map<String, String> toSpringProperties(String databaseUrl) {
		URI uri;
		try {
			uri = URI.create(databaseUrl.strip());
		}
		catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(VARIABLE + " — не адрес базы: проверь, что строка скопирована целиком");
		}
		if (!"postgres".equals(uri.getScheme()) && !"postgresql".equals(uri.getScheme())) {
			throw new IllegalArgumentException(VARIABLE + " должен начинаться с postgresql://");
		}
		if (uri.getHost() == null || uri.getRawPath() == null || uri.getRawPath().length() < 2) {
			throw new IllegalArgumentException(VARIABLE + " должен содержать адрес сервера и имя базы");
		}
		StringBuilder jdbc = new StringBuilder("jdbc:postgresql://").append(uri.getHost());
		if (uri.getPort() > 0) {
			jdbc.append(':').append(uri.getPort());
		}
		jdbc.append(uri.getRawPath());
		String query = uri.getRawQuery() == null ? "" : Arrays.stream(uri.getRawQuery().split("&"))
				// libpq-параметр, которого JDBC-драйвер не знает
				.filter(param -> !param.isEmpty() && !param.startsWith("channel_binding="))
				.collect(Collectors.joining("&"));
		if (!query.isEmpty()) {
			jdbc.append('?').append(query);
		}

		Map<String, String> properties = new LinkedHashMap<>();
		properties.put("spring.datasource.url", jdbc.toString());
		String userInfo = uri.getRawUserInfo();
		if (userInfo != null) {
			int colon = userInfo.indexOf(':');
			properties.put("spring.datasource.username", decode(colon < 0 ? userInfo : userInfo.substring(0, colon)));
			properties.put("spring.datasource.password", colon < 0 ? "" : decode(userInfo.substring(colon + 1)));
		}
		// Облачные базы засыпают без запросов и тарифицируют часы работы: пул не держит
		// простаивающие соединения, иначе база не уснёт никогда
		properties.put("spring.datasource.hikari.minimum-idle", "0");
		properties.put("spring.datasource.hikari.maximum-pool-size", "5");
		properties.put("spring.datasource.hikari.idle-timeout", "60000");
		return properties;
	}

	/**
	 * Если задан {@code DATABASE_URL}, а явного {@code SPRING_DATASOURCE_URL} нет — подключаемся к нему.
	 * Системные свойства важнее application.yml, поэтому H2 из конфига при этом не используется.
	 */
	public static void applyFromEnvironment(Map<String, String> environment) {
		String url = environment.get(VARIABLE);
		if (url == null || url.isBlank() || environment.containsKey("SPRING_DATASOURCE_URL")) {
			return;
		}
		toSpringProperties(url).forEach((key, value) -> {
			if (System.getProperty(key) == null) {
				System.setProperty(key, value);
			}
		});
	}

	private static String decode(String value) {
		return URLDecoder.decode(value, StandardCharsets.UTF_8);
	}
}
