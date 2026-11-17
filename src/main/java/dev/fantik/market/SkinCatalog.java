package dev.fantik.market;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.MappingIterator;
import tools.jackson.databind.json.JsonMapper;

/**
 * Справочник скинов CS2 (оружие, ножи, перчатки): название, редкость, картинка.
 * Исходник весит ~32 МБ, поэтому читается потоком и сохраняется на диск в сжатом виде —
 * после первого запуска приложение стартует без сети.
 */
public class SkinCatalog implements Catalog {

	private static final Logger log = LoggerFactory.getLogger(SkinCatalog.class);

	private final HttpFetcher http;
	private final JsonMapper json;
	private final URI url;
	private final Duration maxAge;
	private final Path cacheFile;

	private volatile Map<String, SkinMeta> byName = Map.of();
	private volatile long fetchedAtMs;

	public SkinCatalog(HttpFetcher http, JsonMapper json, String url, Duration maxAge, Path cacheDir) {
		this.http = http;
		this.json = json;
		this.url = URI.create(url);
		this.maxAge = maxAge;
		this.cacheFile = cacheDir.resolve("catalog.json");
	}

	@Override
	public void load() {
		if (!Files.isRegularFile(cacheFile)) {
			return;
		}
		try {
			CacheFile cached = json.readValue(cacheFile.toFile(), CacheFile.class);
			Map<String, SkinMeta> map = new LinkedHashMap<>();
			cached.skins().forEach(s -> map.put(s.marketHashName(), s));
			this.byName = Map.copyOf(map);
			this.fetchedAtMs = cached.fetchedAtMs();
			log.info("Skin catalog loaded from disk cache: {} items", map.size());
		}
		catch (RuntimeException e) {
			log.warn("Cannot read catalog cache {}: {}", cacheFile, e.getMessage());
		}
	}

	@Override
	public synchronized void ensureFresh() {
		long age = System.currentTimeMillis() - fetchedAtMs;
		if (!byName.isEmpty() && age < maxAge.toMillis()) {
			return;
		}
		try {
			long started = System.nanoTime();
			Map<String, SkinMeta> fresh = download();
			if (fresh.size() < 1000) {
				throw new IllegalStateException("suspiciously small catalog: " + fresh.size());
			}
			this.byName = Map.copyOf(fresh);
			this.fetchedAtMs = System.currentTimeMillis();
			saveToDisk(fresh);
			log.info("Skin catalog downloaded: {} items in {} ms", fresh.size(),
					Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
		catch (RuntimeException e) {
			log.warn("Skin catalog refresh failed ({}), keeping what we have: {} items",
					e.getMessage(), byName.size());
		}
	}

	@Override
	public Optional<SkinMeta> find(String marketHashName) {
		return Optional.ofNullable(byName.get(marketHashName));
	}

	@Override
	public Map<String, SkinMeta> all() {
		return byName;
	}

	private Map<String, SkinMeta> download() {
		return http.get(url, "gzip", body -> {
			Map<String, SkinMeta> result = new LinkedHashMap<>(32_000);
			// Одни и те же строки (оружие, редкость, картинка разных степеней износа) повторяются тысячи раз
			Map<String, String> pool = new HashMap<>();
			try (MappingIterator<RawSkin> skins = json.readerFor(RawSkin.class).readValues(body)) {
				while (skins.hasNext()) {
					RawSkin raw = skins.next();
					if (raw.marketHashName() == null || raw.image() == null) {
						continue;
					}
					// У Doppler-ов несколько фаз под одним рыночным именем — берём первую
					result.putIfAbsent(raw.marketHashName(), toMeta(raw, pool));
				}
			}
			return result;
		});
	}

	private static SkinMeta toMeta(RawSkin raw, Map<String, String> pool) {
		return new SkinMeta(
				raw.marketHashName(),
				intern(pool, raw.weapon() == null ? null : raw.weapon().name()),
				intern(pool, raw.pattern() == null ? null : raw.pattern().name()),
				intern(pool, raw.wear() == null ? null : raw.wear().name()),
				intern(pool, raw.category() == null ? null : raw.category().name()),
				intern(pool, raw.rarity() == null ? null : raw.rarity().name()),
				intern(pool, raw.rarity() == null ? null : raw.rarity().color()),
				Boolean.TRUE.equals(raw.stattrak()),
				Boolean.TRUE.equals(raw.souvenir()),
				intern(pool, raw.image()));
	}

	private static String intern(Map<String, String> pool, String value) {
		if (value == null) {
			return null;
		}
		String existing = pool.putIfAbsent(value, value);
		return existing != null ? existing : value;
	}

	private void saveToDisk(Map<String, SkinMeta> skins) {
		try {
			Files.createDirectories(cacheFile.getParent());
			json.writeValue(cacheFile.toFile(), new CacheFile(fetchedAtMs, new ArrayList<>(skins.values())));
		}
		catch (IOException | RuntimeException e) {
			log.warn("Cannot save catalog cache: {}", e.getMessage());
		}
	}

	record CacheFile(long fetchedAtMs, List<SkinMeta> skins) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record RawSkin(
			@JsonProperty("market_hash_name") String marketHashName,
			Named weapon,
			Named category,
			Named pattern,
			Named wear,
			// В исходных данных у части предметов здесь null, а не false
			Boolean stattrak,
			Boolean souvenir,
			Rarity rarity,
			String image) {

		@JsonIgnoreProperties(ignoreUnknown = true)
		record Named(String name) {
		}

		@JsonIgnoreProperties(ignoreUnknown = true)
		record Rarity(String name, String color) {
		}
	}
}
