package dev.fantik.steam;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import dev.fantik.config.FantikProperties;
import dev.fantik.market.HttpFetcher;
import dev.fantik.steam.SteamInventoryClient.InventoryPage;
import dev.fantik.steam.SteamInventoryClient.SteamInventory;
import dev.fantik.steam.SteamInventoryClient.SteamItem;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Разбор ответа steamcommunity.com/inventory без похода в сеть. */
class SteamInventoryParsingTest {

	private static final String PAGE = """
			{
			  "assets": [
			    {"appid": 730, "contextid": "2", "assetid": "1", "classid": "100", "instanceid": "5", "amount": "1"},
			    {"appid": 730, "contextid": "2", "assetid": "2", "classid": "100", "instanceid": "5", "amount": "1"},
			    {"appid": 730, "contextid": "2", "assetid": "3", "classid": "200", "instanceid": "0", "amount": "3"},
			    {"appid": 730, "contextid": "2", "assetid": "4", "classid": "999", "instanceid": "0", "amount": "1"}
			  ],
			  "descriptions": [
			    {"classid": "100", "instanceid": "5", "icon_url": "abc", "name": "AK-47 | Redline",
			     "market_hash_name": "AK-47 | Redline (Field-Tested)", "name_color": "D2D2D2", "marketable": 1,
			     "tags": [{"category": "Type", "localized_tag_name": "Rifle"},
			              {"category": "Rarity", "localized_tag_name": "Classified", "color": "d32ce6"}]},
			    {"classid": "200", "instanceid": "0", "icon_url": "def", "name": "Dreams & Nightmares Case",
			     "market_hash_name": "Dreams & Nightmares Case", "name_color": "D2D2D2", "marketable": 1, "tags": []}
			  ],
			  "more_items": 1,
			  "last_assetid": "4",
			  "total_inventory_count": 6,
			  "success": 1
			}
			""";

	@Test
	void flattensAssetsUsingTheirDescriptions() {
		InventoryPage page = JsonMapper.builder().build().readValue(PAGE, InventoryPage.class);
		List<SteamItem> items = new ArrayList<>();

		SteamInventoryClient.collect(page, items);

		// два AK + три кейса одной стопкой; ассет без описания пропущен
		assertThat(items).hasSize(5);
		assertThat(items).filteredOn(i -> i.marketHashName().equals("AK-47 | Redline (Field-Tested)")).hasSize(2);
		assertThat(items).filteredOn(i -> i.marketHashName().equals("Dreams & Nightmares Case")).hasSize(3);
		assertThat(page.moreItems()).isEqualTo(1);
		assertThat(page.lastAssetId()).isEqualTo("4");
	}

	private static SteamInventoryClient client() {
		return new SteamInventoryClient(new HttpFetcher(), JsonMapper.builder().build(),
				new FantikProperties(null, null, null, new FantikProperties.Steam(300, 5)));
	}

	@Test
	void acceptsInventorySavedFromTheBrowserAsSeveralPages() {
		byte[] page = PAGE.getBytes(StandardCharsets.UTF_8);

		SteamInventory inventory = client().parse(List.of(page, page));

		assertThat(inventory.items()).hasSize(10);
		assertThat(inventory.steamId()).isNull();
	}

	@Test
	void rejectsUploadsThatAreNotASteamInventory() {
		assertThatThrownBy(() -> client().parse(List.of("<html>Sign in</html>".getBytes(StandardCharsets.UTF_8))))
				.isInstanceOf(SteamImportException.class);
		assertThatThrownBy(() -> client().parse(List.of("{\"success\": false}".getBytes(StandardCharsets.UTF_8))))
				.isInstanceOf(SteamImportException.class);
		assertThatThrownBy(() -> client().parse(List.of("null".getBytes(StandardCharsets.UTF_8))))
				.isInstanceOf(SteamImportException.class);
	}

	@Test
	void takesRarityColourFromTagsAndFallsBackToNameColour() {
		InventoryPage page = JsonMapper.builder().build().readValue(PAGE, InventoryPage.class);
		List<SteamItem> items = new ArrayList<>();

		SteamInventoryClient.collect(page, items);

		SteamItem rifle = items.get(0);
		assertThat(rifle.rarityColor()).isEqualTo("#d32ce6");
		assertThat(rifle.image()).isEqualTo("https://community.akamai.steamstatic.com/economy/image/abc");
		assertThat(items.get(4).rarityColor()).isEqualTo("#D2D2D2");
	}
}
