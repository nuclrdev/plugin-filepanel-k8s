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
import java.util.regex.Pattern;

/**
 * Pure construction of kubectl argument vectors (never shell strings).
 *
 * <p>Every command names its context and namespace explicitly, as {@code --context=<name>}: the
 * joined form, so a context name that starts with a dash can never be read as a flag. The
 * kubeconfig's current context is never relied on or changed, so switching it in another terminal
 * cannot redirect a command the panel already shows.
 *
 * <p>Object, namespace and container names are checked against Kubernetes' own naming rules before
 * they are placed on a command line. A name the API server could never have issued is refused here
 * rather than passed to kubectl, where it might be read as a flag.
 */
final class KubectlCommands {

	/** RFC 1123 subdomain, the widest name rule Kubernetes applies to the kinds listed here. */
	private static final Pattern NAME = Pattern.compile("[a-z0-9]([-a-z0-9.]{0,251}[a-z0-9])?");

	/** Data keys of ConfigMaps and Secrets. */
	private static final Pattern DATA_KEY = Pattern.compile("[-._a-zA-Z0-9]{1,253}");

	/** The shell a pod terminal runs: bash when the image has it, else sh. No quotes, on purpose. */
	static final String SHELL_SCRIPT = "command -v bash >/dev/null 2>&1 && exec bash || exec sh";

	private KubectlCommands() {
	}

	static List<String> configView() {
		return List.of("config", "view", "-o", "json");
	}

	static List<String> namespaces(String context) {
		return List.of(context(context), "get", "namespaces", "-o", "json");
	}

	static List<String> list(String context, String namespace, K8sKind kind) {
		return List.of(context(context), namespace(namespace), "get", kind.resource(), "-o", "json");
	}

	static List<String> get(String context, String namespace, K8sKind kind, String name, String output) {
		return List.of(context(context), namespace(namespace), "get", kind.resource(), name(name), "-o", output);
	}

	static List<String> describe(String context, String namespace, K8sKind kind, String name) {
		return List.of(context(context), namespace(namespace), "describe", kind.resource(), name(name));
	}

	static List<String> podEvents(String context, String namespace, String pod) {
		return List.of(context(context), namespace(namespace), "get", "events",
				"--field-selector=involvedObject.kind=Pod,involvedObject.name=" + name(pod),
				"--sort-by=.lastTimestamp");
	}

	static List<String> logs(String context, String namespace, String pod, String container, boolean previous,
			int tail) {
		var args = new ArrayList<>(List.of(context(context), namespace(namespace), "logs", name(pod),
				"--container=" + name(container), "--tail=" + tail, "--timestamps"));
		if (previous) {
			args.add("--previous");
		}
		return List.copyOf(args);
	}

	static List<String> delete(String context, String namespace, K8sKind kind, String name) {
		return List.of(context(context), namespace(namespace), "delete", kind.resource(), name(name), "--wait=false");
	}

	static List<String> scale(String context, String namespace, K8sKind kind, String name, int replicas) {
		if (!kind.scalable()) {
			throw new IllegalArgumentException(kind.resource() + " cannot be scaled");
		}
		if (replicas < 0) {
			throw new IllegalArgumentException("replicas must not be negative");
		}
		return List.of(context(context), namespace(namespace), "scale", kind.resource() + "/" + name(name),
				"--replicas=" + replicas);
	}

	static List<String> rolloutRestart(String context, String namespace, K8sKind kind, String name) {
		if (!kind.restartable()) {
			throw new IllegalArgumentException(kind.resource() + " has no rollout");
		}
		return List.of(context(context), namespace(namespace), "rollout", "restart", kind.resource() + "/" + name(name));
	}

	static List<String> exec(String context, String namespace, String pod, String container) {
		return List.of(context(context), namespace(namespace), "exec", "--stdin", "--tty", name(pod),
				"--container=" + name(container), "--", "sh", "-c", SHELL_SCRIPT);
	}

	/** A data key, checked; used only to pick a value out of JSON, never placed on a command line. */
	static String dataKey(String key) {
		if (key == null || !DATA_KEY.matcher(key).matches()) {
			throw new IllegalArgumentException("not a valid data key: " + key);
		}
		return key;
	}

	static String name(String name) {
		if (name == null || !NAME.matcher(name).matches()) {
			throw new IllegalArgumentException("not a valid Kubernetes name: " + name);
		}
		return name;
	}

	private static String context(String context) {
		if (context == null || context.isBlank() || context.contains("\n") || context.contains("\0")) {
			throw new IllegalArgumentException("not a valid context name: " + context);
		}
		return "--context=" + context;
	}

	private static String namespace(String namespace) {
		return "--namespace=" + name(namespace);
	}
}
