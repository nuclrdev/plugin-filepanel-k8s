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

import static dev.nuclr.plugin.core.panel.k8s.Json.dash;
import static dev.nuclr.plugin.core.panel.k8s.Json.integer;
import static dev.nuclr.plugin.core.panel.k8s.Json.text;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;

import tools.jackson.databind.JsonNode;

/**
 * The resource kinds the panel lists, with the columns {@code kubectl get} prints for each.
 *
 * <p>Every column is computed from the same {@code -o json} list that produced the rows, so a
 * listing costs one kubectl call however many columns it shows.
 */
enum K8sKind {

	NAMESPACES("namespaces", false, List.of("Status", "Age"), (item, now) -> columns(
			"Status", text(item, "status", "phase"),
			"Age", age(item, now))),

	PODS("pods", true, List.of("Ready", "Status", "Restarts", "Age", "Node", "IP"), (item, now) -> {
		int ready = 0;
		int restarts = 0;
		for (JsonNode container : item.path("status").path("containerStatuses")) {
			if (container.path("ready").asBoolean(false)) ready++;
			restarts += container.path("restartCount").asInt(0);
		}
		return columns(
				"Ready", ready + "/" + item.path("spec").path("containers").size(),
				"Status", PodStatus.of(item),
				"Restarts", String.valueOf(restarts),
				"Age", age(item, now),
				"Node", text(item, "spec", "nodeName"),
				"IP", text(item, "status", "podIP"));
	}),

	DEPLOYMENTS("deployments", true, List.of("Ready", "Up-to-date", "Available", "Age", "Image"),
			(item, now) -> columns(
					"Ready", integer(item, "status", "readyReplicas") + "/" + integer(item, "spec", "replicas"),
					"Up-to-date", String.valueOf(integer(item, "status", "updatedReplicas")),
					"Available", String.valueOf(integer(item, "status", "availableReplicas")),
					"Age", age(item, now),
					"Image", images(item.path("spec").path("template")))),

	STATEFULSETS("statefulsets", true, List.of("Ready", "Age", "Image"), (item, now) -> columns(
			"Ready", integer(item, "status", "readyReplicas") + "/" + integer(item, "spec", "replicas"),
			"Age", age(item, now),
			"Image", images(item.path("spec").path("template")))),

	DAEMONSETS("daemonsets", true, List.of("Desired", "Ready", "Up-to-date", "Age"), (item, now) -> columns(
			"Desired", String.valueOf(integer(item, "status", "desiredNumberScheduled")),
			"Ready", String.valueOf(integer(item, "status", "numberReady")),
			"Up-to-date", String.valueOf(integer(item, "status", "updatedNumberScheduled")),
			"Age", age(item, now))),

	JOBS("jobs", true, List.of("Completions", "Status", "Age"), (item, now) -> columns(
			"Completions", integer(item, "status", "succeeded") + "/"
					+ Math.max(1, integer(item, "spec", "completions")),
			"Status", jobStatus(item),
			"Age", age(item, now))),

	CRONJOBS("cronjobs", true, List.of("Schedule", "Suspend", "Last run", "Age"), (item, now) -> columns(
			"Schedule", text(item, "spec", "schedule"),
			"Suspend", item.path("spec").path("suspend").asBoolean(false) ? "True" : "False",
			"Last run", Ages.since(text(item, "status", "lastScheduleTime"), now),
			"Age", age(item, now))),

	SERVICES("services", true, List.of("Type", "Cluster IP", "External IP", "Ports", "Age"),
			(item, now) -> columns(
					"Type", text(item, "spec", "type"),
					"Cluster IP", text(item, "spec", "clusterIP"),
					"External IP", externalIp(item),
					"Ports", ports(item),
					"Age", age(item, now))),

	INGRESSES("ingresses", true, List.of("Class", "Hosts", "Address", "Age"), (item, now) -> columns(
			"Class", text(item, "spec", "ingressClassName"),
			"Hosts", hosts(item),
			"Address", loadBalancer(item),
			"Age", age(item, now))),

	CONFIGMAPS("configmaps", true, List.of("Keys", "Age"), (item, now) -> columns(
			"Keys", String.valueOf(item.path("data").size() + item.path("binaryData").size()),
			"Age", age(item, now))),

	SECRETS("secrets", true, List.of("Type", "Keys", "Age"), (item, now) -> columns(
			"Type", text(item, "type"),
			"Keys", String.valueOf(item.path("data").size()),
			"Age", age(item, now))),

	PVCS("persistentvolumeclaims", true, List.of("Status", "Volume", "Capacity", "Storage class", "Age"),
			(item, now) -> columns(
					"Status", text(item, "status", "phase"),
					"Volume", text(item, "spec", "volumeName"),
					"Capacity", text(item.path("status").path("capacity"), "storage"),
					"Storage class", text(item, "spec", "storageClassName"),
					"Age", age(item, now)));

	private final String resource;
	private final boolean namespaced;
	private final List<String> columns;
	private final BiFunction<JsonNode, Instant, Map<String, String>> extractor;

	K8sKind(String resource, boolean namespaced, List<String> columns,
			BiFunction<JsonNode, Instant, Map<String, String>> extractor) {
		this.resource = resource;
		this.namespaced = namespaced;
		this.columns = columns;
		this.extractor = extractor;
	}

	/** The name kubectl takes for this kind, such as {@code deployments}. */
	String resource() {
		return resource;
	}

	boolean namespaced() {
		return namespaced;
	}

	/** The panel columns, Name first. */
	List<String> columns() {
		var all = new ArrayList<String>(columns.size() + 1);
		all.add("Name");
		all.addAll(columns);
		return List.copyOf(all);
	}

	/** Opened as a folder rather than viewed as a file. */
	boolean folder() {
		return this == PODS || this == CONFIGMAPS || this == SECRETS;
	}

	/** {@code kubectl scale} applies. */
	boolean scalable() {
		return this == DEPLOYMENTS || this == STATEFULSETS;
	}

	/** {@code kubectl rollout restart} applies. */
	boolean restartable() {
		return this == DEPLOYMENTS || this == STATEFULSETS || this == DAEMONSETS;
	}

	/** The kinds listed inside a namespace, in folder order. */
	static List<K8sKind> namespacedKinds() {
		return Arrays.stream(values()).filter(K8sKind::namespaced).toList();
	}

	static K8sKind byResource(String resource) {
		for (K8sKind kind : values()) {
			if (kind.resource.equals(resource)) return kind;
		}
		return null;
	}

	/** Reduce one item of a {@code -o json} list to a panel row. */
	KubeObject row(JsonNode item, Instant now) {
		Map<String, String> values = new LinkedHashMap<>();
		extractor.apply(item, now).forEach((column, value) -> values.put(column, dash(value)));
		var containers = new ArrayList<String>();
		var restarted = new ArrayList<String>();
		if (this == PODS) {
			for (JsonNode container : item.path("spec").path("containers")) {
				containers.add(text(container, "name"));
			}
			for (JsonNode container : item.path("status").path("containerStatuses")) {
				if (container.path("restartCount").asInt(0) > 0) {
					restarted.add(text(container, "name"));
				}
			}
		}
		return new KubeObject(this, text(item, "metadata", "namespace"), text(item, "metadata", "name"),
				values, health(values), containers, restarted, controlled(item));
	}

	/**
	 * Whether an owner reference names the object's managing controller. Only {@code controller: true}
	 * does; any other owner reference just ties the object's lifetime to its owner, and nothing
	 * promises to replace it once deleted.
	 */
	static boolean controlled(JsonNode item) {
		for (JsonNode owner : item.path("metadata").path("ownerReferences")) {
			if (owner.path("controller").asBoolean(false)) {
				return true;
			}
		}
		return false;
	}

	private KubeObject.Health health(Map<String, String> values) {
		return switch (this) {
			case PODS -> PodStatus.health(values.getOrDefault("Status", ""));
			case DEPLOYMENTS, STATEFULSETS -> belowDesired(values.get("Ready"));
			case JOBS -> switch (values.getOrDefault("Status", "")) {
				case "Failed" -> KubeObject.Health.FAILING;
				case "Running", "Pending" -> KubeObject.Health.WAITING;
				default -> KubeObject.Health.HEALTHY;
			};
			case PVCS -> switch (values.getOrDefault("Status", "")) {
				case "Bound" -> KubeObject.Health.HEALTHY;
				case "Lost" -> KubeObject.Health.FAILING;
				default -> KubeObject.Health.WAITING;
			};
			case NAMESPACES -> "Terminating".equals(values.get("Status"))
					? KubeObject.Health.WAITING : KubeObject.Health.HEALTHY;
			default -> KubeObject.Health.HEALTHY;
		};
	}

	private static KubeObject.Health belowDesired(String ready) {
		String[] parts = ready == null ? new String[0] : ready.split("/");
		return parts.length == 2 && !parts[0].equals(parts[1]) ? KubeObject.Health.WAITING : KubeObject.Health.HEALTHY;
	}

	private static Map<String, String> columns(String... pairs) {
		Map<String, String> map = new LinkedHashMap<>();
		for (int index = 0; index + 1 < pairs.length; index += 2) {
			map.put(pairs[index], pairs[index + 1]);
		}
		return map;
	}

	private static String age(JsonNode item, Instant now) {
		return Ages.since(text(item, "metadata", "creationTimestamp"), now);
	}

	private static String images(JsonNode template) {
		var images = new ArrayList<String>();
		for (JsonNode container : template.path("spec").path("containers")) {
			images.add(text(container, "image"));
		}
		return String.join(",", images);
	}

	private static String jobStatus(JsonNode item) {
		for (JsonNode condition : item.path("status").path("conditions")) {
			if ("True".equals(text(condition, "status"))) {
				String type = text(condition, "type");
				if ("Complete".equals(type)) return "Complete";
				if ("Failed".equals(type)) return "Failed";
			}
		}
		return integer(item, "status", "active") > 0 ? "Running" : "Pending";
	}

	private static String externalIp(JsonNode item) {
		var addresses = new ArrayList<String>();
		for (JsonNode ip : item.path("spec").path("externalIPs")) {
			addresses.add(ip.asText(""));
		}
		String balancer = loadBalancer(item);
		if (!balancer.isEmpty()) addresses.add(balancer);
		if (!addresses.isEmpty()) return String.join(",", addresses);
		return "LoadBalancer".equals(text(item, "spec", "type")) ? "<pending>" : "<none>";
	}

	private static String loadBalancer(JsonNode item) {
		var addresses = new ArrayList<String>();
		for (JsonNode entry : item.path("status").path("loadBalancer").path("ingress")) {
			String ip = text(entry, "ip");
			addresses.add(ip.isEmpty() ? text(entry, "hostname") : ip);
		}
		return String.join(",", addresses);
	}

	private static String ports(JsonNode item) {
		var ports = new ArrayList<String>();
		for (JsonNode port : item.path("spec").path("ports")) {
			String node = text(port, "nodePort");
			ports.add(text(port, "port") + (node.isEmpty() ? "" : ":" + node) + "/" + text(port, "protocol"));
		}
		return String.join(",", ports);
	}

	private static String hosts(JsonNode item) {
		var hosts = new ArrayList<String>();
		for (JsonNode rule : item.path("spec").path("rules")) {
			String host = text(rule, "host");
			hosts.add(host.isEmpty() ? "*" : host);
		}
		return String.join(",", hosts);
	}
}
