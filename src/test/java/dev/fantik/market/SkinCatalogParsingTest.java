package dev.fantik.market;

import static org.assertj.core.api.Assertions.assertThat;

import dev.fantik.market.SkinCatalog.RawSkin;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class SkinCatalogParsingTest {

	private final JsonMapper json = JsonMapper.builder().build();

	@Test
	void readsTheFieldsTheGameNeedsAndIgnoresTheRest() {
		RawSkin skin = json.readValue("""
				{"id": "skin-1", "name": "AK-47 | Redline (Field-Tested)", "description": "…",
				 "weapon": {"id": "weapon_ak47", "weapon_id": 7, "name": "AK-47"},
				 "category": {"id": "rifles", "name": "Rifles"},
				 "pattern": {"id": "cu_ak47_cobra", "name": "Redline"},
				 "wear": {"id": "wear_2", "name": "Field-Tested"},
				 "stattrak": false, "souvenir": false,
				 "rarity": {"id": "rarity_legendary_weapon", "name": "Classified", "color": "#d32ce6"},
				 "market_hash_name": "AK-47 | Redline (Field-Tested)",
				 "image": "https://example.invalid/ak.png"}
				""", RawSkin.class);

		assertThat(skin.marketHashName()).isEqualTo("AK-47 | Redline (Field-Tested)");
		assertThat(skin.weapon().name()).isEqualTo("AK-47");
		assertThat(skin.rarity().color()).isEqualTo("#d32ce6");
		assertThat(skin.stattrak()).isFalse();
	}

	/** В настоящем справочнике у ванильных ножей и части предметов флаги приходят как null. */
	@Test
	void toleratesNullFlags() {
		RawSkin skin = json.readValue("""
				{"market_hash_name": "★ Bayonet", "wear": null, "pattern": null,
				 "stattrak": null, "souvenir": null, "image": "https://example.invalid/knife.png"}
				""", RawSkin.class);

		assertThat(skin.stattrak()).isNull();
		assertThat(skin.souvenir()).isNull();
		assertThat(skin.wear()).isNull();
	}
}
