package dev.fantik.market;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Справочник Dota 2: вшитая выжимка, разбор прайс-листа потоком и отсев не-косметики. */
class DotaCatalogTest {

	/** Вместо сети — заготовленный ответ market.dota2.net. */
	private static final class StubHttp extends HttpFetcher {

		private final String body;
		private int calls;

		private StubHttp(String body) {
			this.body = body;
		}

		@Override
		public <T> T get(URI uri, String acceptEncoding, BodyReader<T> reader) {
			calls++;
			try {
				return reader.read(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
			}
			catch (IOException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private static final String PRICE_LIST = """
			{"success": true, "time": 1794929765, "currency": "USD", "items": {
			  "644964380_0": {"price": "19.962", "market_hash_name": "Manifold Paradox", "ru_rarity": "Arcana",
			                  "ru_quality": "Standard", "text_color": "D2D2D2", "bg_color": ""},
			  "644964380_93973071": {"price": "21.000", "market_hash_name": "Manifold Paradox", "ru_rarity": "Arcana"},
			  "231580917_0": {"price": "330.000", "market_hash_name": "Dragonclaw Hook", "ru_rarity": "Immortal",
			                  "nested": {"ignored": [1, 2, 3]}},
			  "2209582655_0": {"price": "27.539", "market_hash_name": "Inscribed Bladeform Legacy", "ru_rarity": "Arcana"},
			  "111_0": {"price": "0.005", "market_hash_name": "1w Team Team Sticker - TI 2024", "ru_rarity": "Rare"},
			  "222_0": {"price": "0.150", "market_hash_name": "Treasure of the Crimson Witness", "ru_rarity": "Rare"},
			  "333_0": {"price": "1.000", "market_hash_name": "Mystery Item", "ru_rarity": ""},
			  "444_0": {"price": "2.000", "market_hash_name": "Seasonal Spray Thing Without Rarity", "ru_rarity": "Сезонное"},
			  "555_0": {"price": "3.000", "market_hash_name": "Golden Moonfall", "ru_rarity": "Сезонное"}
			}, "trailer": [1, 2]}
			""";

	@TempDir
	Path cacheDir;

	private final JsonMapper json = JsonMapper.builder().build();

	@Test
	void thePriceListIsReadAsAStreamAndOnlyHeroCosmeticsStay() {
		DotaCatalog catalog = new DotaCatalog(new StubHttp(PRICE_LIST), json, "http://dota.invalid/prices",
				Duration.ofDays(30), cacheDir);

		assertThat(catalog.parse(new ByteArrayInputStream(PRICE_LIST.getBytes(StandardCharsets.UTF_8))))
				.extracting(DotaCatalog.Entry::n)
				.containsExactly("Manifold Paradox", "Dragonclaw Hook", "Inscribed Bladeform Legacy", "Golden Moonfall");
	}

	@Test
	void eachItemGetsItsRarityColourAndASteamImageByClassId() {
		DotaCatalog catalog = new DotaCatalog(new StubHttp(PRICE_LIST), json, "http://dota.invalid/prices",
				Duration.ofDays(30), cacheDir);

		catalog.replaceWith(catalog.download());

		SkinMeta arcana = catalog.find("Manifold Paradox").orElseThrow();
		assertThat(arcana.category()).isEqualTo("Arcana");
		assertThat(arcana.rarity()).isEqualTo("Аркана");
		assertThat(arcana.rarityColor()).isEqualTo("#ade55c");
		assertThat(arcana.image()).isEqualTo("https://community.steamstatic.com/economy/image/class/570/644964380");
		assertThat(catalog.find("Golden Moonfall").orElseThrow().category()).isEqualTo("Seasonal");
		assertThat(catalog.find("Treasure of the Crimson Witness")).isEmpty();

		// Сохранённая копия переживает перезапуск
		DotaCatalog restarted = new DotaCatalog(new StubHttp("{}"), json, "http://dota.invalid/prices",
				Duration.ofDays(30), cacheDir);
		restarted.load();
		assertThat(restarted.find("Dragonclaw Hook")).isPresent();
	}

	@Test
	void aSuspiciouslySmallDownloadDoesNotReplaceTheCatalog() {
		DotaCatalog catalog = new DotaCatalog(new StubHttp(PRICE_LIST), json, "http://dota.invalid/prices",
				Duration.ZERO, cacheDir);
		catalog.load();
		int bundled = catalog.size();

		catalog.ensureFresh();

		assertThat(catalog.size()).isEqualTo(bundled);
	}

	@Test
	void withoutACacheTheBundledSnapshotIsUsedAndTheNetworkIsNotTouched() {
		StubHttp http = new StubHttp(PRICE_LIST);
		DotaCatalog catalog = new DotaCatalog(http, json, "http://dota.invalid/prices", Duration.ofDays(36500),
				cacheDir);

		catalog.load();
		catalog.ensureFresh();

		assertThat(catalog.size()).isGreaterThan(15_000);
		assertThat(catalog.find("Fiery Soul of the Slayer")).get()
				.satisfies(meta -> assertThat(meta.category()).isEqualTo("Arcana"));
		assertThat(catalog.all().keySet()).noneMatch(name -> name.contains("Sticker"));
		assertThat(http.calls).isZero();
	}
}
