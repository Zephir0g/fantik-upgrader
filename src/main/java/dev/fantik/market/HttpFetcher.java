package dev.fantik.market;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.time.Duration;
import java.util.zip.GZIPInputStream;

import org.brotli.dec.BrotliInputStream;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

/**
 * Тонкая обёртка над {@link RestClient} для больших внешних JSON-ов: отдаёт тело потоком и сама
 * разжимает Brotli/gzip (Skinport принимает только {@code Accept-Encoding: br}).
 */
@Component
public class HttpFetcher {

	@FunctionalInterface
	public interface BodyReader<T> {
		T read(InputStream body) throws IOException;
	}

	/** Сервер ответил не 2xx. */
	public static class HttpStatusException extends RuntimeException {

		private final int status;
		private final Long retryAfterSeconds;

		public HttpStatusException(URI uri, int status) {
			this(uri, status, null);
		}

		public HttpStatusException(URI uri, int status, Long retryAfterSeconds) {
			super("HTTP " + status + " from " + uri.getHost());
			this.status = status;
			this.retryAfterSeconds = retryAfterSeconds;
		}

		public int status() {
			return status;
		}

		/** Сколько секунд сервер просит подождать (заголовок Retry-After), если он это сказал. */
		public Long retryAfterSeconds() {
			return retryAfterSeconds;
		}
	}

	private final RestClient client;

	public HttpFetcher() {
		SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
		factory.setConnectTimeout(Duration.ofSeconds(10));
		factory.setReadTimeout(Duration.ofSeconds(60));
		this.client = RestClient.builder()
				.requestFactory(factory)
				.defaultHeader(HttpHeaders.USER_AGENT, "fantik-upgrader/0.1")
				.build();
	}

	public <T> T get(URI uri, String acceptEncoding, BodyReader<T> reader) {
		return client.get()
				.uri(uri)
				.header(HttpHeaders.ACCEPT_ENCODING, acceptEncoding)
				.exchange((request, response) -> {
					int status = response.getStatusCode().value();
					if (status < 200 || status >= 300) {
						throw new HttpStatusException(uri, status,
								parseSeconds(response.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)));
					}
					String encoding = response.getHeaders().getFirst(HttpHeaders.CONTENT_ENCODING);
					try (InputStream body = decode(encoding, response.getBody())) {
						return reader.read(body);
					}
				});
	}

	private static Long parseSeconds(String retryAfter) {
		try {
			return retryAfter == null ? null : Long.valueOf(retryAfter.trim());
		}
		catch (NumberFormatException e) {
			return null; // дата вместо секунд — редкость, обойдёмся паузой по умолчанию
		}
	}

	private static InputStream decode(String encoding, InputStream raw) throws IOException {
		if (encoding == null) {
			return raw;
		}
		return switch (encoding.trim().toLowerCase()) {
			case "br" -> new BrotliInputStream(raw);
			case "gzip", "x-gzip" -> new GZIPInputStream(raw);
			default -> raw;
		};
	}
}
