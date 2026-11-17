package dev.fantik.market;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.zip.GZIPInputStream;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.ObjectReader;
import tools.jackson.databind.json.JsonMapper;

/**
 * Справочник косметики Dota 2: рыночное имя, редкость и картинка. Источник — прайс-лист market.dota2.net
 * с идентификаторами классов Steam; по classid Steam сам отдаёт картинку предмета.
 *
 * <p>Исходник весит ~70 МБ, поэтому в jar вшита готовая выжимка (около 20 тысяч предметов), а сеть
 * нужна, только когда она устарела. Наклейки, карточки игроков, билеты и сундуки отсеиваются — как
 * кейсы и наклейки на витрине CS2.
 */
public class DotaCatalog implements Catalog {

	private static final Logger log = LoggerFactory.getLogger(DotaCatalog.class);

	static final String IMAGE_BASE = "https://community.steamstatic.com/economy/image/class/570/";
	private static final String SEED_RESOURCE = "/seed/dota2-catalog.json.gz";
	/** Не косметика героев: такие предметы на витрину не попадают. Тот же список — в скрипте выжимки. */
	static final Pattern NOT_COSMETIC = Pattern.compile("Sticker|Player Card|^Autograph: |Ticket|Spray|Emoticon"
			+ "|Treasure|Chest|Cache|Capsule|Gift|\\bPack\\b|Charm|Bundle|Prediction|Compendium|Battle Pass"
			+ "|Loading Screen|HUD|Music Pack|Announcer", Pattern.CASE_INSENSITIVE);

	/** Редкость предмета Dota 2: код для фильтра, название для карточки и цвет полоски. */
	public enum Rarity {
		COMMON("Common", "Обычный", "#b0c3d9"),
		UNCOMMON("Uncommon", "Необычный", "#5e98d9"),
		RARE("Rare", "Редкий", "#4b69ff"),
		MYTHICAL("Mythical", "Мифический", "#8847ff"),
		LEGENDARY("Legendary", "Легендарный", "#d32ce6"),
		IMMORTAL("Immortal", "Бессмертный", "#e4ae39"),
		ARCANA("Arcana", "Аркана", "#ade55c"),
		ANCIENT("Ancient", "Древний", "#eb4b4b"),
		SEASONAL("Seasonal", "Сезонный", "#fff34f");

		private final String code;
		private final String title;
		private final String color;

		Rarity(String code, String title, String color) {
			this.code = code;
			this.title = title;
			this.color = color;
		}

		public String code() {
			return code;
		}

		public String title() {
			return title;
		}

		public String color() {
			return color;
		}

		/** Редкость по названию из прайс-листа; у сезонных предметов оно приходит по-русски. */
		static Optional<Rarity> of(String raw) {
			if (raw == null) {
				return Optional.empty();
			}
			if ("Сезонное".equals(raw)) {
				return Optional.of(SEASONAL);
			}
			for (Rarity rarity : values()) {
				if (rarity.code.equalsIgnoreCase(raw)) {
					return Optional.of(rarity);
				}
			}
			return Optional.empty();
		}
	}

	/** Строка выжимки: имя, classid, редкость (короткие ключи — файл вшит в jar). */
	record Entry(String n, String c, String r) {
	}

	record CacheFile(long fetchedAtMs, List<Entry> items) {
	}

	private final HttpFetcher http;
	private final JsonMapper json;
	private final URI url;
	private final Duration maxAge;
	private final Path cacheFile;

	private volatile Map<String, SkinMeta> byName = Map.of();
	private volatile long fetchedAtMs;

	public DotaCatalog(HttpFetcher http, JsonMapper json, String url, Duration maxAge, Path cacheDir) {
		this.http = http;
		this.json = json;
		this.url = URI.create(url);
		this.maxAge = maxAge;
		this.cacheFile = cacheDir.resolve("catalog.json");
	}

	@Override
	public void load() {
		if (Files.isRegularFile(cacheFile)) {
			try {
				use(json.readValue(cacheFile.toFile(), CacheFile.class));
				log.info("Dota 2 catalog loaded from disk cache: {} items", byName.size());
				return;
			}
			catch (RuntimeException e) {
				log.warn("Cannot read Dota 2 catalog cache {}: {}", cacheFile, e.getMessage());
			}
		}
		try (InputStream resource = DotaCatalog.class.getResourceAsStream(SEED_RESOURCE)) {
			if (resource != null) {
				use(json.readValue(new GZIPInputStream(resource), CacheFile.class));
				log.info("Dota 2 catalog loaded from the bundled snapshot: {} items", byName.size());
			}
		}
		catch (IOException | RuntimeException e) {
			log.warn("Cannot read the bundled Dota 2 catalog: {}", e.getMessage());
		}
	}

	@Override
	public synchronized void ensureFresh() {
		if (!byName.isEmpty() && System.currentTimeMillis() - fetchedAtMs < maxAge.toMillis()) {
			return;
		}
		try {
			long started = System.nanoTime();
			List<Entry> fresh = download();
			if (fresh.size() < 1000) {
				throw new IllegalStateException("suspiciously small catalog: " + fresh.size());
			}
			replaceWith(fresh);
			log.info("Dota 2 catalog downloaded: {} items in {} ms", byName.size(),
					Duration.ofNanos(System.nanoTime() - started).toMillis());
		}
		catch (RuntimeException e) {
			// 70 МБ не качаем каждую минуту: следующая попытка — через час
			this.fetchedAtMs = System.currentTimeMillis() - maxAge.toMillis() + Duration.ofHours(1).toMillis();
			log.warn("Dota 2 catalog refresh failed ({}), keeping what we have: {} items", e.getMessage(),
					byName.size());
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

	/** Справочник в виде, удобном для разбора потока: читается по одному предмету. */
	List<Entry> download() {
		return http.get(url, "gzip", this::parse);
	}

	/**
	 * Прайс-лист вида {"items": {"classid_instanceid": {...}, ...}} разбирается потоком: целиком
	 * в память 70 МБ JSON на бесплатном хостинге не влезают.
	 */
	List<Entry> parse(InputStream body) {
		Map<String, Entry> result = new LinkedHashMap<>(32_000);
		// Предмет читается из середины потока — дальше идут следующие, это не ошибка
		ObjectReader items = json.readerFor(RawItem.class).without(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
		try (JsonParser parser = json.createParser(body)) {
			if (parser.nextToken() != JsonToken.START_OBJECT) {
				throw new IllegalStateException("not a JSON object");
			}
			while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
				String field = parser.currentName();
				JsonToken value = parser.nextToken();
				if (!"items".equals(field) || value != JsonToken.START_OBJECT) {
					parser.skipChildren();
					continue;
				}
				while (parser.nextToken() == JsonToken.PROPERTY_NAME) {
					String key = parser.currentName();
					parser.nextToken();
					RawItem raw = items.readValue(parser);
					Entry entry = toEntry(key, raw);
					if (entry != null) {
						result.putIfAbsent(entry.n(), entry);
					}
				}
			}
		}
		return List.copyOf(result.values());
	}

	private static Entry toEntry(String key, RawItem raw) {
		if (raw == null || raw.name() == null || raw.name().isBlank() || NOT_COSMETIC.matcher(raw.name()).find()) {
			return null;
		}
		Optional<Rarity> rarity = Rarity.of(raw.rarity());
		if (rarity.isEmpty()) {
			return null;
		}
		int underscore = key.indexOf('_');
		String classId = underscore < 0 ? key : key.substring(0, underscore);
		return new Entry(raw.name(), classId, rarity.get().code());
	}

	/** Новый справочник: сразу в работу и на диск, чтобы после перезапуска не качать заново. */
	void replaceWith(List<Entry> entries) {
		CacheFile file = new CacheFile(System.currentTimeMillis(), entries);
		use(file);
		save(file);
	}

	private void use(CacheFile file) {
		Map<String, SkinMeta> map = new LinkedHashMap<>(file.items().size() * 2);
		for (Entry entry : file.items()) {
			if (entry.n() == null || entry.c() == null || NOT_COSMETIC.matcher(entry.n()).find()) {
				continue;
			}
			Rarity rarity = Rarity.of(entry.r()).orElse(Rarity.COMMON);
			map.put(entry.n(), new SkinMeta(entry.n(), null, null, null, rarity.code(), rarity.title(), rarity.color(),
					false, false, IMAGE_BASE + entry.c()));
		}
		this.byName = Map.copyOf(map);
		this.fetchedAtMs = file.fetchedAtMs();
	}

	private void save(CacheFile file) {
		try {
			Files.createDirectories(cacheFile.getParent());
			json.writeValue(cacheFile.toFile(), file);
		}
		catch (RuntimeException | IOException e) {
			log.warn("Cannot save Dota 2 catalog cache: {}", e.getMessage());
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record RawItem(@JsonProperty("market_hash_name") String name, @JsonProperty("ru_rarity") String rarity) {
	}
}
