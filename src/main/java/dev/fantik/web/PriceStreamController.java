package dev.fantik.web;

import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import dev.fantik.market.MarketService;
import dev.fantik.market.PriceService;
import dev.fantik.market.PricesUpdatedEvent;
import dev.fantik.web.MarketApiController.TickerEntry;
import org.springframework.context.event.EventListener;
import org.springframework.http.MediaType;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

/**
 * Server-Sent Events: сервер сам сообщает открытым вкладкам, что цены обновились,
 * и страница перечитывает инвентарь и витрину — без опроса по таймеру.
 */
@RestController
public class PriceStreamController {

	/** То, что уходит в браузер событием {@code prices}. */
	public record PriceTick(PriceService.FeedStatus feed, int changed, List<TickerEntry> movers) {
	}

	private static final long CONNECTION_TTL_MS = Duration.ofMinutes(30).toMillis();

	private final List<SseEmitter> emitters = new CopyOnWriteArrayList<>();
	private final MarketService market;

	public PriceStreamController(MarketService market) {
		this.market = market;
	}

	@GetMapping(path = "/api/prices/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
	public SseEmitter stream() {
		// По истечении срока соединение закрывается, а браузерный EventSource сам переподключается
		SseEmitter emitter = new SseEmitter(CONNECTION_TTL_MS);
		emitter.onCompletion(() -> emitters.remove(emitter));
		emitter.onTimeout(emitter::complete);
		emitter.onError(error -> emitters.remove(emitter));
		emitters.add(emitter);
		send(emitter, "hello", new PriceTick(market.feed(), 0, List.of()));
		return emitter;
	}

	@EventListener
	public void onPricesUpdated(PricesUpdatedEvent event) {
		PriceTick tick = new PriceTick(event.feed(), event.changed(), TickerEntry.ofMovers(event.movers()));
		for (SseEmitter emitter : emitters) {
			send(emitter, "prices", tick);
		}
	}

	/**
	 * Между обновлениями цен соединение молчит до минуты, а прокси хостингов рвут "тихие"
	 * соединения. Комментарий SSE браузер игнорирует, но для прокси это признак жизни.
	 */
	@Scheduled(fixedRate = 20_000)
	public void heartbeat() {
		for (SseEmitter emitter : emitters) {
			try {
				emitter.send(SseEmitter.event().comment("still here"));
			}
			catch (IOException | IllegalStateException e) {
				emitters.remove(emitter);
			}
		}
	}

	private void send(SseEmitter emitter, String eventName, PriceTick payload) {
		try {
			emitter.send(SseEmitter.event().name(eventName).data(payload, MediaType.APPLICATION_JSON));
		}
		catch (IOException | IllegalStateException e) {
			// Вкладку закрыли — забываем про неё
			emitters.remove(emitter);
		}
	}
}
