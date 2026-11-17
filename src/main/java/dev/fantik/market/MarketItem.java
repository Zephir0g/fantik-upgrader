package dev.fantik.market;

import java.math.BigDecimal;

/** Скин из справочника вместе с его текущей ценой. */
public record MarketItem(SkinMeta meta, BigDecimal price, BigDecimal previousPrice, String searchKey) {

	public String name() {
		return meta.marketHashName();
	}
}
