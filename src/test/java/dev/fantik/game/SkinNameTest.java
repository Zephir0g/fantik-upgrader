package dev.fantik.game;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class SkinNameTest {

	@Test
	void plainWeaponSkin() {
		SkinName name = SkinName.parse("AK-47 | Redline (Field-Tested)");
		assertThat(name.title()).isEqualTo("AK-47");
		assertThat(name.subtitle()).isEqualTo("Redline");
		assertThat(name.wear()).isEqualTo("FT");
		assertThat(name.stattrak()).isFalse();
		assertThat(name.souvenir()).isFalse();
	}

	@Test
	void stattrakKnifeKeepsStar() {
		SkinName name = SkinName.parse("★ StatTrak™ Karambit | Doppler (Factory New)");
		assertThat(name.title()).isEqualTo("★ Karambit");
		assertThat(name.subtitle()).isEqualTo("Doppler");
		assertThat(name.wear()).isEqualTo("FN");
		assertThat(name.stattrak()).isTrue();
	}

	@Test
	void vanillaKnifeHasNoWear() {
		SkinName name = SkinName.parse("★ Bayonet");
		assertThat(name.title()).isEqualTo("★ Bayonet");
		assertThat(name.subtitle()).isEqualTo("Vanilla");
		assertThat(name.wear()).isNull();
	}

	@Test
	void souvenirSkin() {
		SkinName name = SkinName.parse("Souvenir AWP | Dragon Lore (Minimal Wear)");
		assertThat(name.title()).isEqualTo("AWP");
		assertThat(name.souvenir()).isTrue();
		assertThat(name.wear()).isEqualTo("MW");
	}

	@Test
	void nonSkinItemsSurviveParsing() {
		SkinName sticker = SkinName.parse("Sticker | Natus Vincere (Holo) | Katowice 2014");
		assertThat(sticker.title()).isEqualTo("Sticker");
		assertThat(sticker.subtitle()).isEqualTo("Natus Vincere (Holo) | Katowice 2014");
		assertThat(sticker.wear()).isNull();

		SkinName box = SkinName.parse("Dreams & Nightmares Case");
		assertThat(box.title()).isEqualTo("Dreams & Nightmares Case");
		assertThat(box.subtitle()).isEmpty();
	}
}
