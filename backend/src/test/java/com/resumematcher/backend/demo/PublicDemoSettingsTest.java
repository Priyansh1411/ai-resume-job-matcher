package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class PublicDemoSettingsTest {

	@Test
	void isOffByDefaultAndWithAnyAiSettingWhenOff() {
		assertThat(new PublicDemoSettings(false, false, false, false).isEnabled()).isFalse();
		assertThat(new PublicDemoSettings(false, true, true, true).isEnabled()).isFalse();
	}

	@Test
	void runsWithEveryAiFeatureOff() {
		assertThat(new PublicDemoSettings(true, false, false, false).isEnabled()).isTrue();
	}

	@Test
	void refusesToStartWithAnythingThatWouldSendTextToAnAiProvider() {
		for (boolean[] flags : new boolean[][] {{true, false, false}, {false, true, false}, {false, false, true}}) {
			assertThatThrownBy(() -> new PublicDemoSettings(true, flags[0], flags[1], flags[2]))
					.isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("public-demo.enabled=true requires");
		}
	}

	@Test
	void theApplicationDoesNotStartInDemoModeWithAiAnalysisOn() {
		new ApplicationContextRunner().withUserConfiguration(PublicDemoSettings.class)
				.withPropertyValues("public-demo.enabled=true", "analysis.enabled=true")
				.run(context -> assertThat(context).hasFailed().getFailure()
						.hasRootCauseInstanceOf(IllegalStateException.class)
						.rootCause().hasMessageContaining("public-demo.enabled=true requires"));
		new ApplicationContextRunner().withUserConfiguration(PublicDemoSettings.class)
				.withPropertyValues("public-demo.enabled=true")
				.run(context -> assertThat(context).hasNotFailed());
	}

	@Test
	void retentionIsSevenDays() {
		assertThat(PublicDemoSettings.RETENTION).isEqualTo(Duration.ofDays(7));
	}

}
