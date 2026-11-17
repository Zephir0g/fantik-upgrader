package dev.fantik.steam;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import dev.fantik.config.FantikProperties;
import dev.fantik.market.HttpFetcher;
import dev.fantik.market.HttpFetcher.HttpStatusException;
import dev.fantik.market.SteamGame;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.util.UriComponentsBuilder;
import tools.jackson.databind.json.JsonMapper;

/**
 * Читает публичный инвентарь CS2 или Dota 2 из Steam Community. Только чтение: ни логина, ни ключей,
 * ни трейдов — игра получает список названий и выдаёт их виртуальные копии.
 */
@Component
public class SteamInventoryClient {

	private static final Logger log = LoggerFactory.getLogger(SteamInventoryClient.class);

	private static final String COMMUNITY = "https://steamcommunity.com";
	private static final String IMAGE_BASE = "https://community.akamai.steamstatic.com/economy/image/";
	private static final int PAGE_SIZE = 1000;

	private static final Pattern STEAM_ID = Pattern.compile("^\\d{17}$");
	private static final Pattern PROFILE_URL = Pattern.compile("/profiles/(\\d{17})");
	private static final Pattern VANITY_URL = Pattern.compile("/id/([^/?#\\s]+)");
	private static final Pattern VANITY_NAME = Pattern.compile("^[A-Za-z0-9_-]{2,64}$");
	private static final Pattern XML_ID = Pattern.compile("<steamID64>(\\d{17})</steamID64>");
	private static final Pattern XML_NAME = Pattern.compile("<steamID><!\\[CDATA\\[(.*?)]]></steamID>");

	/** Один предмет инвентаря — ровно то, что нужно игре. */
	public record SteamItem(String marketHashName, String image, String rarityColor) {
	}

	public record SteamInventory(SteamGame game, String steamId, String profileName, List<SteamItem> items) {

		/** Инвентарь CS2. */
		public SteamInventory(String steamId, String profileName, List<SteamItem> items) {
			this(SteamGame.CS2, steamId, profileName, items);
		}
	}

	private record Profile(String steamId, String name) {
	}

	private final HttpFetcher http;
	private final JsonMapper json;
	private final FantikProperties.Steam config;

	public SteamInventoryClient(HttpFetcher http, JsonMapper json, FantikProperties properties) {
		this.http = http;
		this.json = json;
		this.config = properties.steam();
	}

	/**
	 * @param reference SteamID64, ссылка на профиль или короткое имя из ссылки вида /id/имя
	 */
	public SteamInventory fetch(String reference, SteamGame game) {
		Profile profile = resolve(reference == null ? "" : reference.trim());
		List<SteamItem> items = new ArrayList<>();
		String startAssetId = null;
		for (int page = 0; page < config.maxPages(); page++) {
			InventoryPage inventoryPage = fetchPage(profile.steamId(), game, startAssetId);
			if (inventoryPage == null) {
				break;
			}
			collect(inventoryPage, items);
			if (inventoryPage.moreItems() == null || inventoryPage.moreItems() == 0
					|| inventoryPage.lastAssetId() == null) {
				break;
			}
			startAssetId = inventoryPage.lastAssetId();
		}
		log.info("Steam inventory import ({}): {} items", game.title(), items.size());
		return new SteamInventory(game, profile.steamId(), profile.name(), items);
	}

	/**
	 * Инвентарь из файлов, которые игрок сам сохранил из браузера: Steam нередко отклоняет
	 * автоматические запросы (HTTP 429), а в обычном браузере та же ссылка открывается.
	 *
	 * @param pages содержимое одной или нескольких страниц ответа steamcommunity.com/inventory/…
	 */
	public SteamInventory parse(List<byte[]> pages) {
		return parse(pages, SteamGame.CS2);
	}

	public SteamInventory parse(List<byte[]> pages, SteamGame game) {
		List<SteamItem> items = new ArrayList<>();
		for (byte[] page : pages) {
			InventoryPage parsed;
			try {
				parsed = json.readValue(page, InventoryPage.class);
			}
			catch (RuntimeException e) {
				throw new SteamImportException(notAnInventory(game));
			}
			if (parsed == null || parsed.assets() == null || parsed.descriptions() == null) {
				throw new SteamImportException(notAnInventory(game));
			}
			collect(parsed, items);
		}
		log.info("Steam inventory import from file ({}): {} items", game.title(), items.size());
		return new SteamInventory(game, null, null, items);
	}

	private static String notAnInventory(SteamGame game) {
		return "Файл не похож на инвентарь Steam. Нужен JSON, который открывается по ссылке "
				+ "steamcommunity.com/inventory/<SteamID64>/" + game.appId() + "/2";
	}

	/** Раскладывает страницу ответа Steam в плоский список предметов. */
	static void collect(InventoryPage page, List<SteamItem> out) {
		if (page.assets() == null || page.descriptions() == null) {
			return;
		}
		Map<String, Description> byClass = new HashMap<>();
		for (Description d : page.descriptions()) {
			byClass.put(d.classId() + "_" + d.instanceId(), d);
		}
		for (Asset asset : page.assets()) {
			Description d = byClass.get(asset.classId() + "_" + asset.instanceId());
			if (d == null || d.marketHashName() == null || d.marketHashName().isBlank()) {
				continue;
			}
			SteamItem item = new SteamItem(d.marketHashName(),
					d.iconUrl() == null ? null : IMAGE_BASE + d.iconUrl(), rarityColor(d));
			int amount = parseAmount(asset.amount());
			for (int i = 0; i < amount; i++) {
				out.add(item);
			}
		}
	}

	private Profile resolve(String reference) {
		if (reference.isEmpty()) {
			throw new SteamImportException("Укажи SteamID64 или ссылку на профиль Steam — либо загрузи инвентарь файлом");
		}
		if (STEAM_ID.matcher(reference).matches()) {
			return new Profile(reference, lookupName("/profiles/" + reference));
		}
		Matcher profile = PROFILE_URL.matcher(reference);
		if (profile.find()) {
			return new Profile(profile.group(1), lookupName("/profiles/" + profile.group(1)));
		}
		Matcher vanityUrl = VANITY_URL.matcher(reference);
		String vanity = vanityUrl.find() ? vanityUrl.group(1)
				: VANITY_NAME.matcher(reference).matches() ? reference : null;
		if (vanity == null || !VANITY_NAME.matcher(vanity).matches()) {
			throw new SteamImportException(
					"Не похоже на профиль Steam. Подойдёт SteamID64 (17 цифр) или ссылка steamcommunity.com/id/…");
		}
		String xml = fetchProfileXml("/id/" + vanity);
		Matcher id = XML_ID.matcher(xml);
		if (!id.find()) {
			throw new SteamImportException("Профиль Steam «" + vanity + "» не найден");
		}
		return new Profile(id.group(1), extractName(xml));
	}

	private String lookupName(String profilePath) {
		try {
			return extractName(fetchProfileXml(profilePath));
		}
		catch (RuntimeException e) {
			return null; // имя профиля — украшение, без него можно
		}
	}

	private static String extractName(String xml) {
		Matcher name = XML_NAME.matcher(xml);
		return name.find() ? name.group(1) : null;
	}

	private String fetchProfileXml(String profilePath) {
		URI uri = UriComponentsBuilder.fromUriString(COMMUNITY + profilePath + "/")
				.queryParam("xml", 1)
				.build()
				.toUri();
		try {
			return http.get(uri, "gzip", body -> new String(body.readAllBytes(), StandardCharsets.UTF_8));
		}
		catch (HttpStatusException e) {
			throw new SteamImportException(statusMessage(e.status(), null));
		}
		catch (RuntimeException e) {
			throw new SteamImportException("Не удалось связаться со Steam. Проверь интернет и попробуй ещё раз");
		}
	}

	private InventoryPage fetchPage(String steamId, SteamGame game, String startAssetId) {
		UriComponentsBuilder builder = UriComponentsBuilder
				.fromUriString(COMMUNITY + "/inventory/" + steamId + "/" + game.appId() + "/2")
				.queryParam("l", "english")
				.queryParam("count", PAGE_SIZE);
		if (startAssetId != null) {
			builder.queryParam("start_assetid", startAssetId);
		}
		try {
			return http.get(builder.build().toUri(), "gzip", body -> json.readValue(body, InventoryPage.class));
		}
		catch (HttpStatusException e) {
			throw new SteamImportException(statusMessage(e.status(), game));
		}
		catch (RuntimeException e) {
			throw new SteamImportException("Не удалось прочитать инвентарь Steam. Попробуй ещё раз чуть позже");
		}
	}

	private static String statusMessage(int status, SteamGame game) {
		return switch (status) {
			case 401, 403 -> "Инвентарь скрыт. Открой его в Steam: Профиль → Настройки приватности → Инвентарь: «Открытый»";
			case 429 -> "Steam отклонил автоматический запрос (так бывает и с открытым инвентарём). "
					+ "Попробуй позже или загрузи инвентарь файлом — инструкция ниже";
			case 400, 404, 500 -> "Steam не отдал инвентарь: профиль не найден"
					+ (game == null ? "" : " или в нём нет предметов " + game.title());
			default -> "Steam ответил ошибкой " + status + ". Попробуй позже";
		};
	}

	private static String rarityColor(Description d) {
		if (d.tags() != null) {
			for (Tag tag : d.tags()) {
				if ("Rarity".equals(tag.category()) && tag.color() != null && !tag.color().isBlank()) {
					return "#" + tag.color();
				}
			}
		}
		return d.nameColor() == null || d.nameColor().isBlank() ? null : "#" + d.nameColor();
	}

	private static int parseAmount(String amount) {
		try {
			return Math.max(1, Math.min(Integer.parseInt(amount), 100));
		}
		catch (RuntimeException e) {
			return 1;
		}
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record InventoryPage(
			List<Asset> assets,
			List<Description> descriptions,
			@JsonProperty("more_items") Integer moreItems,
			@JsonProperty("last_assetid") String lastAssetId) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Asset(
			@JsonProperty("classid") String classId,
			@JsonProperty("instanceid") String instanceId,
			String amount) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Description(
			@JsonProperty("classid") String classId,
			@JsonProperty("instanceid") String instanceId,
			@JsonProperty("icon_url") String iconUrl,
			@JsonProperty("market_hash_name") String marketHashName,
			@JsonProperty("name_color") String nameColor,
			List<Tag> tags) {
	}

	@JsonIgnoreProperties(ignoreUnknown = true)
	record Tag(String category, String color) {
	}
}
