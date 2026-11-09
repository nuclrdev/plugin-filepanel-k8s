/*

  Copyright 2026 Sergio, Nuclr (https://nuclr.dev)

  Licensed under the Apache License, Version 2.0 (the "License");
  you may not use this file except in compliance with the License.
  You may obtain a copy of the License at

  http://www.apache.org/licenses/LICENSE-2.0

  Unless required by applicable law or agreed to in writing, software
  distributed under the License is distributed on an "AS IS" BASIS,
  WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
  See the License for the specific language governing permissions and
  limitations under the License.

*/
package dev.nuclr.plugin.core.panel.k8s;

import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;

/** kubectl-style ages: {@code 45s}, {@code 12m}, {@code 5h}, {@code 3d}. */
final class Ages {

	private Ages() {
	}

	static String since(String timestamp, Instant now) {
		if (timestamp == null || timestamp.isBlank()) {
			return "-";
		}
		try {
			return format(Duration.between(Instant.parse(timestamp), now));
		} catch (DateTimeParseException e) {
			return "-";
		}
	}

	static String format(Duration age) {
		long seconds = Math.max(0, age.toSeconds());
		if (seconds < 120) {
			return seconds + "s";
		}
		long minutes = seconds / 60;
		if (minutes < 120) {
			return minutes + "m";
		}
		long hours = minutes / 60;
		if (hours < 48) {
			return hours + "h";
		}
		return hours / 24 + "d";
	}
}
