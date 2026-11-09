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

import java.util.List;
import java.util.Map;

/**
 * One row of a kind folder: a Kubernetes object reduced to what the panel shows.
 *
 * @param columns    the values for {@link K8sKind#columns()}, already formatted
 * @param containers a pod's container names, in spec order; empty for other kinds
 * @param restarted  the pod's containers that have restarted, so have a previous run to show; empty
 *                   for other kinds
 * @param controlled whether an owner reference marks a controller ({@code controller: true}), so
 *                   deleting the object gets it replaced; other owner references only express a
 *                   dependency and promise no replacement
 */
record KubeObject(K8sKind kind, String namespace, String name, Map<String, String> columns, Health health,
		List<String> containers, List<String> restarted, boolean controlled) {

	/** How a row reads at a glance; the panel colours rows by it once the SDK allows. */
	enum Health {
		HEALTHY,
		WAITING,
		FAILING
	}

	KubeObject {
		columns = Map.copyOf(columns);
		containers = List.copyOf(containers);
		restarted = List.copyOf(restarted);
	}
}
