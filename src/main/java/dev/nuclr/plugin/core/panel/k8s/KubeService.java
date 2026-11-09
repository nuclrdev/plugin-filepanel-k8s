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
import java.util.function.BooleanSupplier;

/**
 * Everything the panel asks of a cluster. {@link CliKubeService} answers it with kubectl; tests use
 * a fake, so no unit test needs a cluster.
 *
 * <p>Every call blocks and honours {@code cancelled}; none may run on the event dispatch thread.
 */
interface KubeService extends AutoCloseable {

	List<KubeContext> contexts(BooleanSupplier cancelled) throws KubeException;

	List<KubeObject> namespaces(String context, BooleanSupplier cancelled) throws KubeException;

	List<KubeObject> list(String context, String namespace, K8sKind kind, BooleanSupplier cancelled)
			throws KubeException;

	/** The object as YAML. kubectl already leaves managed fields out. */
	String yaml(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException;

	String describe(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException;

	String podEvents(String context, String namespace, String pod, BooleanSupplier cancelled) throws KubeException;

	String logs(String context, String namespace, String pod, String container, boolean previous,
			BooleanSupplier cancelled) throws KubeException;

	/** The keys of a ConfigMap or Secret, sorted. Values are not fetched. */
	List<String> dataKeys(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException;

	/** One value of a ConfigMap or Secret; a Secret's value is returned decoded. Never cached. */
	String dataValue(String context, String namespace, K8sKind kind, String name, String key,
			BooleanSupplier cancelled) throws KubeException;

	void delete(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException;

	void scale(String context, String namespace, K8sKind kind, String name, int replicas, BooleanSupplier cancelled)
			throws KubeException;

	void rolloutRestart(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException;

	/** The full command line, executable first, that opens a shell in a pod's container. */
	List<String> shellCommand(String context, String namespace, String pod, String container);

	/** Forget cached listings, so the next open asks the cluster again. */
	void invalidate();

	/** Stop every kubectl process still running. */
	@Override
	void close();
}
