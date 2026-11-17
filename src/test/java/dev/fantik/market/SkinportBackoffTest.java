package dev.fantik.market;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.math.BigDecimal;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tools.jackson.databind.json.JsonMapper;

/** Skinport банит за частые запросы и продлевает бан каждым новым — провайдер обязан молчать, пока просят. */
class SkinportBackoffTest {

	/** Вместо сети: либо отдаёт заранее заготовленный JSON, либо отвечает "429 Too Many Requests". */
	private static final class StubHttp extends HttpFetcher {

		private String body;
		private int calls;

		@Override
		public <T> T get(URI uri, String acceptEncoding, BodyReader<T> reader) {
			calls++;
			if (body == null) {
				throw new HttpStatusException(uri, 429, 1917L);
			}
			try {
				return reader.read(new ByteArrayInputStream(body.getBytes(StandardCharsets.UTF_8)));
			}
			catch (IOException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	@TempDir
	Path cacheDir;

	private final StubHttp http = new StubHttp();

	/** Каждый вызов — как после перезапуска: состояние бана читается из файла заново. */
	private SkinportPriceProvider newProvider() {
		return newProvider("http://skinport.invalid/items?app_id=730", new SkinportGate(gateFile()));
	}

	private SkinportPriceProvider newProvider(String url, SkinportGate gate) {
		return new SkinportPriceProvider(http, JsonMapper.builder().build(), url, gate);
	}

	private Path gateFile() {
		return cacheDir.resolve("skinport-retry-after.txt");
	}

	@Test
	void afterTooManyRequestsStaysSilentForAsLongAsTheServerAsked() {
		SkinportPriceProvider provider = newProvider();

		assertThatThrownBy(provider::fetchPrices).isInstanceOf(HttpFetcher.HttpStatusException.class);
		assertThatThrownBy(provider::fetchPrices).hasMessageContaining("rate limited");
		assertThatThrownBy(provider::fetchReferencePrices).hasMessageContaining("rate limited");

		assertThat(http.calls).isEqualTo(1);
	}

	@Test
	void banSurvivesARestart() {
		assertThatThrownBy(newProvider()::fetchPrices).isInstanceOf(HttpFetcher.HttpStatusException.class);

		SkinportPriceProvider restarted = newProvider();
		assertThatThrownBy(restarted::fetchPrices).hasMessageContaining("rate limited");

		assertThat(http.calls).isEqualTo(1);
	}

	@Test
	void aBanOnTheCs2ListSilencesTheDota2ListToo() {
		// Skinport считает запросы по IP: прайс-листы разных игр делят один лимит
		SkinportGate gate = new SkinportGate(gateFile());
		SkinportPriceProvider cs2 = newProvider("http://skinport.invalid/items?app_id=730", gate);
		SkinportPriceProvider dota2 = newProvider("http://skinport.invalid/items?app_id=570", gate);

		assertThatThrownBy(cs2::fetchPrices).isInstanceOf(HttpFetcher.HttpStatusException.class);
		assertThatThrownBy(dota2::fetchReferencePrices).hasMessageContaining("rate limited");

		assertThat(http.calls).isEqualTo(1);
	}

	@Test
	void oneDownloadServesBothLivePricesAndReferencePrices() {
		http.body = """
				[{"market_hash_name": "AK-47 | Redline (Field-Tested)", "min_price": 22.96, "suggested_price": 29.26},
				 {"market_hash_name": "MP7 | Groundwater (Well-Worn)", "min_price": 20.22, "suggested_price": 2.76},
				 {"market_hash_name": "★ Karambit | Doppler (Factory New)", "version": "Phase 1", "min_price": 900, "suggested_price": 950},
				 {"market_hash_name": "★ Karambit | Doppler (Factory New)", "version": "Ruby", "min_price": 9000, "suggested_price": 9500},
				 {"market_hash_name": "Sticker | Nobody Sells", "min_price": null, "suggested_price": 8.37}]
				""";
		SkinportPriceProvider provider = newProvider();

		assertThat(provider.fetchPrices())
				.containsEntry("AK-47 | Redline (Field-Tested)", new BigDecimal("22.96"))
				.containsEntry("MP7 | Groundwater (Well-Worn)", new BigDecimal("2.76"))
				.containsEntry("★ Karambit | Doppler (Factory New)", new BigDecimal("900"))
				.containsEntry("Sticker | Nobody Sells", new BigDecimal("8.37"));
		assertThat(provider.fetchReferencePrices())
				.containsEntry("AK-47 | Redline (Field-Tested)", new BigDecimal("29.26"))
				.containsEntry("★ Karambit | Doppler (Factory New)", new BigDecimal("950"));
		assertThat(http.calls).isEqualTo(1);
	}
}
