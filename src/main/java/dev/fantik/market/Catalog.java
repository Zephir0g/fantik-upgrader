package dev.fantik.market;

import java.util.Map;
import java.util.Optional;

/**
 * Справочник предметов одной игры: название, редкость, картинка. Цены в нём нет — она живёт в
 * {@link PriceService}. На витрину попадают только предметы справочника, у которых есть цена.
 */
public interface Catalog {

	/** Читает сохранённую копию с диска (или вшитую в jar), сеть не трогает. */
	void load();

	/** Скачивает справочник заново, если он устарел. Ошибки сети не пробрасывает. */
	void ensureFresh();

	Optional<SkinMeta> find(String marketHashName);

	Map<String, SkinMeta> all();

	default int size() {
		return all().size();
	}
}
