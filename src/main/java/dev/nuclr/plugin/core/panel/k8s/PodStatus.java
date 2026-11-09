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

import tools.jackson.databind.JsonNode;

/**
 * A pod's Status column, computed the way {@code kubectl get pods} computes it.
 *
 * <p>The phase alone hides almost every problem worth seeing: a pod in CrashLoopBackOff is in
 * phase Running. So a container's waiting or terminated reason wins over the phase, an init
 * container that has not finished shows as {@code Init:<reason>}, and a pod being deleted shows
 * as Terminating whatever its containers say.
 */
final class PodStatus {

	private PodStatus() {
	}

	static String of(JsonNode pod) {
		JsonNode status = pod.path("status");
		String reason = text(status, "reason");
		if (reason.isEmpty()) {
			reason = text(status, "phase");
		}

		JsonNode initStatuses = status.path("initContainerStatuses");
		int initTotal = pod.path("spec").path("initContainers").size();
		int index = 0;
		for (JsonNode init : initStatuses) {
			JsonNode terminated = init.path("state").path("terminated");
			JsonNode waiting = init.path("state").path("waiting");
			if (!terminated.isMissingNode() && terminated.path("exitCode").asInt(0) == 0) {
				index++;
				continue;
			}
			if (!terminated.isMissingNode()) {
				String why = text(terminated, "reason");
				return "Init:" + (why.isEmpty() ? "ExitCode:" + terminated.path("exitCode").asInt() : why);
			}
			String why = text(waiting, "reason");
			if (!why.isEmpty() && !"PodInitializing".equals(why)) {
				return "Init:" + why;
			}
			return "Init:" + index + "/" + initTotal;
		}

		boolean running = false;
		for (JsonNode container : status.path("containerStatuses")) {
			JsonNode state = container.path("state");
			String waiting = text(state.path("waiting"), "reason");
			String terminated = text(state.path("terminated"), "reason");
			if (!waiting.isEmpty()) {
				reason = waiting;
			} else if (!terminated.isEmpty()) {
				reason = terminated;
			} else if (!state.path("terminated").isMissingNode()) {
				int signal = state.path("terminated").path("signal").asInt(0);
				reason = signal != 0 ? "Signal:" + signal
						: "ExitCode:" + state.path("terminated").path("exitCode").asInt();
			} else if (container.path("ready").asBoolean(false) && !state.path("running").isMissingNode()) {
				running = true;
			}
		}
		if ("Completed".equals(reason) && running) {
			reason = "Running";
		}

		if (!pod.path("metadata").path("deletionTimestamp").isMissingNode()) {
			reason = "NodeLost".equals(text(status, "reason")) ? "Unknown" : "Terminating";
		}
		return reason.isEmpty() ? "Unknown" : reason;
	}

	/** How a status reads at a glance. */
	static KubeObject.Health health(String status) {
		return switch (status) {
			case "Running", "Succeeded", "Completed" -> KubeObject.Health.HEALTHY;
			case "Pending", "ContainerCreating", "PodInitializing", "Terminating" -> KubeObject.Health.WAITING;
			default -> status.matches("Init:\\d+/\\d+")
					? KubeObject.Health.WAITING : KubeObject.Health.FAILING;
		};
	}
}
