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

import static dev.nuclr.plugin.core.panel.k8s.Messages.tr;

import java.util.Locale;

/** Converts kubectl diagnostics into stable, user-facing error categories. */
final class KubeErrors {

	private KubeErrors() {
	}

	static KubeException classify(String stderr, int exitCode) {
		String detail = clean(stderr, exitCode);
		String lower = detail.toLowerCase(Locale.ROOT);
		// The API server's own reason, "Error from server (Forbidden)", comes first: an RBAC
		// refusal must not be reported as a login problem just because it names the user.
		if (lower.contains("(forbidden)") || lower.contains(" is forbidden:")) {
			return new KubeException(KubeException.Kind.FORBIDDEN, detail);
		}
		if (lower.contains("(notfound)")) {
			return new KubeException(KubeException.Kind.NOT_FOUND, detail);
		}
		if (lower.contains("(conflict)") || lower.contains("the object has been modified")) {
			return new KubeException(KubeException.Kind.CONFLICT, detail);
		}
		if (lower.contains("unauthorized") || lower.contains("you must be logged in")
				|| lower.contains("provide credentials") || lower.contains("getting credentials")
				|| lower.contains("token has expired") || lower.contains("refresh token")) {
			return new KubeException(KubeException.Kind.UNAUTHORIZED, detail);
		}
		if (lower.contains("unable to connect to the server") || lower.contains("connection refused")
				|| lower.contains("no such host") || lower.contains("i/o timeout")
				|| lower.contains("tls handshake timeout") || lower.contains("context deadline exceeded")
				|| lower.contains("the server is currently unable") || lower.contains("dial tcp")
				|| lower.contains("couldn't get current server api group list")) {
			return new KubeException(KubeException.Kind.UNREACHABLE, detail);
		}
		return new KubeException(KubeException.Kind.COMMAND_FAILED, detail);
	}

	private static String clean(String stderr, int exitCode) {
		String value = stderr == null ? "" : stderr.strip();
		value = value.replaceFirst("(?i)^error:\\s*", "");
		if (value.isBlank()) {
			return tr("error.exit.code", String.valueOf(exitCode));
		}
		return value.length() > 2000 ? value.substring(0, 2000) + "..." : value;
	}
}
