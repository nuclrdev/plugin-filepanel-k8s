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

/**
 * The commands a row offers, decided in one place so the function-key bar, the context menu and
 * {@code act} can never disagree.
 *
 * @param logs    Shift+F3, pods only
 * @param delete  F8 / Delete
 * @param scale   Shift+F5, Deployments and StatefulSets
 * @param restart Shift+F7: a rollout restart for workloads, a recreate for pods
 */
record K8sActions(boolean view, boolean logs, boolean delete, boolean scale, boolean restart) {

	static final K8sActions NONE = new K8sActions(false, false, false, false, false);

	/**
	 * What applies to an object of {@code kind}; writes are withheld from read-only contexts.
	 *
	 * @param controlled whether a controller owns the object; a pod nobody owns is not offered a
	 *                   recreate, because deleting it would only delete it
	 */
	static K8sActions forKind(K8sKind kind, boolean readOnly, boolean controlled) {
		if (kind == null) {
			return NONE;
		}
		boolean writable = !readOnly && kind != K8sKind.NAMESPACES;
		return new K8sActions(true, kind == K8sKind.PODS, writable,
				writable && kind.scalable(),
				writable && (kind.restartable() || kind == K8sKind.PODS && controlled));
	}
}
