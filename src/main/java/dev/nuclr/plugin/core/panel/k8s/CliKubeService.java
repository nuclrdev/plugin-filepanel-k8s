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

import static dev.nuclr.plugin.core.panel.k8s.Json.text;
import static dev.nuclr.plugin.core.panel.k8s.Messages.tr;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;

import lombok.extern.slf4j.Slf4j;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** {@link KubeService} implemented with kubectl's structured output. */
@Slf4j
public final class CliKubeService implements KubeService {

	private static final Duration CONFIG_TIMEOUT = Duration.ofSeconds(10);
	private static final Duration QUERY_TIMEOUT = Duration.ofSeconds(30);
	private static final Duration ACTION_TIMEOUT = Duration.ofMinutes(2);
	/** A listing is reused this long, so going into a pod and back out does not ask again. */
	private static final Duration LIST_CACHE = Duration.ofSeconds(10);
	private static final int LOG_TAIL_LINES = 5000;

	private final Kubectl kubectl = new Kubectl();
	private final ObjectMapper mapper = new ObjectMapper();
	private final Clock clock;
	private final Map<String, Cached> listings = new ConcurrentHashMap<>();

	private record Cached(Instant expires, List<KubeObject> rows) {
	}

	public CliKubeService() {
		this(Clock.systemUTC());
	}

	CliKubeService(Clock clock) {
		this.clock = clock;
	}

	@Override
	public List<KubeContext> contexts(BooleanSupplier cancelled) throws KubeException {
		// config view prints credentials redacted; only names are read from it.
		return parseContexts(json(kubectl.run(KubectlCommands.configView(), CONFIG_TIMEOUT, cancelled).stdout()));
	}

	static List<KubeContext> parseContexts(JsonNode config) {
		String current = text(config, "current-context");
		var contexts = new ArrayList<KubeContext>();
		for (JsonNode entry : config.path("contexts")) {
			String name = text(entry, "name");
			if (name.isEmpty()) continue;
			JsonNode context = entry.path("context");
			contexts.add(new KubeContext(name, text(context, "cluster"), text(context, "user"),
					text(context, "namespace"), name.equals(current)));
		}
		return List.copyOf(contexts);
	}

	@Override
	public List<KubeObject> namespaces(String context, BooleanSupplier cancelled) throws KubeException {
		return cached(context + "\n\nnamespaces", () -> rows(K8sKind.NAMESPACES,
				kubectl.run(KubectlCommands.namespaces(context), QUERY_TIMEOUT, cancelled).stdout()));
	}

	@Override
	public List<KubeObject> list(String context, String namespace, K8sKind kind, BooleanSupplier cancelled)
			throws KubeException {
		return cached(context + '\n' + namespace + '\n' + kind.resource(), () -> rows(kind,
				kubectl.run(KubectlCommands.list(context, namespace, kind), QUERY_TIMEOUT, cancelled).stdout()));
	}

	@Override
	public String yaml(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException {
		return kubectl.run(KubectlCommands.get(context, namespace, kind, name, "yaml"), QUERY_TIMEOUT, cancelled)
				.stdout();
	}

	@Override
	public String describe(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException {
		return kubectl.run(KubectlCommands.describe(context, namespace, kind, name), QUERY_TIMEOUT, cancelled)
				.stdout();
	}

	@Override
	public String podEvents(String context, String namespace, String pod, BooleanSupplier cancelled)
			throws KubeException {
		String events = kubectl.run(KubectlCommands.podEvents(context, namespace, pod), QUERY_TIMEOUT, cancelled)
				.stdout();
		return events.isBlank() ? tr("events.none") : events;
	}

	@Override
	public String logs(String context, String namespace, String pod, String container, boolean previous,
			BooleanSupplier cancelled) throws KubeException {
		String logs = kubectl.run(KubectlCommands.logs(context, namespace, pod, container, previous, LOG_TAIL_LINES),
				QUERY_TIMEOUT, cancelled).stdout();
		return logs.isBlank() ? tr("logs.none") : logs;
	}

	@Override
	public List<String> dataKeys(String context, String namespace, K8sKind kind, String name,
			BooleanSupplier cancelled) throws KubeException {
		JsonNode object = object(context, namespace, kind, name, cancelled);
		var keys = new ArrayList<String>();
		object.path("data").propertyNames().forEach(keys::add);
		object.path("binaryData").propertyNames().forEach(keys::add);
		keys.sort(null);
		return List.copyOf(keys);
	}

	@Override
	public String dataValue(String context, String namespace, K8sKind kind, String name, String key,
			BooleanSupplier cancelled) throws KubeException {
		JsonNode object = object(context, namespace, kind, name, cancelled);
		String checked = KubectlCommands.dataKey(key);
		JsonNode value = object.path("data").path(checked);
		boolean binary = value.isMissingNode();
		if (binary) {
			value = object.path("binaryData").path(checked);
		}
		if (value.isMissingNode() || value.isNull()) {
			throw new KubeException(KubeException.Kind.NOT_FOUND, tr("error.key.missing", key));
		}
		String raw = value.asText("");
		if (kind != K8sKind.SECRETS && !binary) {
			return raw;
		}
		try {
			return new String(Base64.getDecoder().decode(raw), StandardCharsets.UTF_8);
		} catch (IllegalArgumentException e) {
			return raw;
		}
	}

	private JsonNode object(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException {
		return json(kubectl.run(KubectlCommands.get(context, namespace, kind, name, "json"), QUERY_TIMEOUT, cancelled)
				.stdout());
	}

	@Override
	public void delete(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException {
		act(KubectlCommands.delete(context, namespace, kind, name), cancelled);
	}

	@Override
	public void scale(String context, String namespace, K8sKind kind, String name, int replicas,
			BooleanSupplier cancelled) throws KubeException {
		act(KubectlCommands.scale(context, namespace, kind, name, replicas), cancelled);
	}

	@Override
	public void rolloutRestart(String context, String namespace, K8sKind kind, String name,
			BooleanSupplier cancelled) throws KubeException {
		act(KubectlCommands.rolloutRestart(context, namespace, kind, name), cancelled);
	}

	@Override
	public List<String> shellCommand(String context, String namespace, String pod, String container) {
		var command = new ArrayList<String>();
		command.add(Kubectl.executable());
		command.addAll(KubectlCommands.exec(context, namespace, pod, container));
		return List.copyOf(command);
	}

	private void act(List<String> args, BooleanSupplier cancelled) throws KubeException {
		try {
			kubectl.run(args, ACTION_TIMEOUT, cancelled);
		} finally {
			// Whatever kubectl reported, the cluster may have changed: never show a stale listing.
			invalidate();
		}
	}

	@Override
	public void invalidate() {
		listings.clear();
	}

	@Override
	public void close() {
		kubectl.close();
		listings.clear();
	}

	@FunctionalInterface
	private interface Loader {
		List<KubeObject> load() throws KubeException;
	}

	private List<KubeObject> cached(String key, Loader loader) throws KubeException {
		Instant now = clock.instant();
		Cached hit = listings.get(key);
		if (hit != null && hit.expires().isAfter(now)) {
			return hit.rows();
		}
		List<KubeObject> rows = loader.load();
		listings.put(key, new Cached(now.plus(LIST_CACHE), rows));
		return rows;
	}

	List<KubeObject> rows(K8sKind kind, String output) throws KubeException {
		Instant now = clock.instant();
		var rows = new ArrayList<KubeObject>();
		for (JsonNode item : json(output).path("items")) {
			rows.add(kind.row(item, now));
		}
		return List.copyOf(rows);
	}

	private JsonNode json(String output) throws KubeException {
		try {
			return mapper.readTree(output == null || output.isBlank() ? "{}" : output);
		} catch (RuntimeException e) {
			log.warn("kubectl printed output that is not JSON: {}", e.getMessage());
			throw new KubeException(KubeException.Kind.COMMAND_FAILED, tr("error.not.json"), e);
		}
	}
}
