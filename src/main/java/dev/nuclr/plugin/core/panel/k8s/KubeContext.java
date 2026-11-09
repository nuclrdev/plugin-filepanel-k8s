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

/** One kubeconfig context, as {@code kubectl config view} reports it; credentials are never read. */
record KubeContext(String name, String cluster, String user, String namespace, boolean current) {

	/** The namespace the context opens in, {@code default} when it names none. */
	String defaultNamespace() {
		return namespace == null || namespace.isBlank() ? "default" : namespace;
	}
}
