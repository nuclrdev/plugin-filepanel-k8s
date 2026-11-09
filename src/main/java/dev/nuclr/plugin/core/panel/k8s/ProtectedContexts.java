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

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Which contexts need more than one keystroke to change, and which may not be changed at all.
 *
 * <p>A <em>protected</em> context (by default any whose name contains {@code prod}, {@code prd} or
 * {@code live}) asks for its name to be typed before any write. A <em>read-only</em> context offers
 * no write commands at all. Both lists are glob patterns, matched case-insensitively against the
 * context name, and can be replaced with a system property or environment variable until Commander
 * has a settings page for plugins.
 */
final class ProtectedContexts {

	static final String PROTECTED_PROPERTY = "nuclr.k8s.protected";
	static final String PROTECTED_ENVIRONMENT = "NUCLR_K8S_PROTECTED";
	static final String READ_ONLY_PROPERTY = "nuclr.k8s.readonly";
	static final String READ_ONLY_ENVIRONMENT = "NUCLR_K8S_READONLY";
	static final String DEFAULT_PROTECTED = "*prod*,*prd*,*live*";

	private final List<Pattern> protectedPatterns;
	private final List<Pattern> readOnlyPatterns;

	ProtectedContexts(String protectedGlobs, String readOnlyGlobs) {
		this.protectedPatterns = compile(protectedGlobs);
		this.readOnlyPatterns = compile(readOnlyGlobs);
	}

	static ProtectedContexts fromEnvironment() {
		return new ProtectedContexts(setting(PROTECTED_PROPERTY, PROTECTED_ENVIRONMENT, DEFAULT_PROTECTED),
				setting(READ_ONLY_PROPERTY, READ_ONLY_ENVIRONMENT, ""));
	}

	boolean isProtected(String context) {
		return matches(protectedPatterns, context) || isReadOnly(context);
	}

	boolean isReadOnly(String context) {
		return matches(readOnlyPatterns, context);
	}

	private static boolean matches(List<Pattern> patterns, String context) {
		if (context == null) return false;
		String name = context.toLowerCase(Locale.ROOT);
		return patterns.stream().anyMatch(pattern -> pattern.matcher(name).matches());
	}

	static List<Pattern> compile(String globs) {
		var patterns = new ArrayList<Pattern>();
		if (globs == null) return patterns;
		for (String glob : globs.split(",")) {
			String trimmed = glob.strip().toLowerCase(Locale.ROOT);
			if (trimmed.isEmpty()) continue;
			var regex = new StringBuilder();
			for (char c : trimmed.toCharArray()) {
				switch (c) {
					case '*' -> regex.append(".*");
					case '?' -> regex.append('.');
					default -> regex.append(Pattern.quote(String.valueOf(c)));
				}
			}
			patterns.add(Pattern.compile(regex.toString()));
		}
		return List.copyOf(patterns);
	}

	private static String setting(String property, String environment, String fallback) {
		String value = System.getProperty(property);
		if (value == null) value = System.getenv(environment);
		return value == null ? fallback : value;
	}
}
