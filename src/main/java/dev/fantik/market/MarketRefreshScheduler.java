package dev.fantik.market;

import dev.fantik.config.FantikProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.stereotype.Component;

/** Запускает периодическое обновление цен после старта приложения (первый такт — сразу). */
@Component
public class MarketRefreshScheduler {

	private static final Logger log = LoggerFactory.getLogger(MarketRefreshScheduler.class);

	private final Markets markets;
	private final TaskScheduler scheduler;
	private final FantikProperties.Market config;

	public MarketRefreshScheduler(Markets markets, TaskScheduler scheduler, FantikProperties properties) {
		this.markets = markets;
		this.scheduler = scheduler;
		this.config = properties.market();
	}

	@EventListener(ApplicationReadyEvent.class)
	public void start() {
		if (!config.autoRefresh()) {
			log.info("Price auto-refresh is disabled (fantik.market.auto-refresh=false)");
			return;
		}
		scheduler.scheduleWithFixedDelay(this::tick, config.refreshInterval());
	}

	private void tick() {
		for (MarketService market : markets.all()) {
			try {
				market.refresh();
			}
			catch (RuntimeException e) {
				// Исключение из задачи отменило бы расписание целиком, а сбой одного рынка — не повод
				// оставлять без цен другой
				log.error("Market refresh failed: {}", market.game().title(), e);
			}
		}
	}
}
