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

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.OpenOption;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Arrays;
import java.util.List;
import java.util.function.BooleanSupplier;

import dev.nuclr.platform.plugin.NuclrResource;

/**
 * Every row the Kubernetes panel shows, addressed by a {@code k8s://} URI.
 *
 * <pre>
 * k8s://                                  contexts
 * k8s://&lt;ctx&gt;/                            namespaces
 * k8s://&lt;ctx&gt;/&lt;ns&gt;/                       kinds
 * k8s://&lt;ctx&gt;/&lt;ns&gt;/&lt;kind&gt;/                objects
 * k8s://&lt;ctx&gt;/&lt;ns&gt;/pods/&lt;pod&gt;/           pod.yaml, describe.txt, events.log, logs/
 * k8s://&lt;ctx&gt;/&lt;ns&gt;/configmaps/&lt;name&gt;/    one file per data key
 * </pre>
 *
 * Context names may hold slashes and colons (EKS names its contexts by ARN), so each segment is
 * URL-encoded; the raw values travel in the metadata, never parsed back out of the URI.
 */
public final class K8sResource extends NuclrResource {

	private static final long serialVersionUID = 1L;

	public static final String ROOT_UUID = "k8s://";

	static final List<String> CONTEXT_COLUMNS = List.of("Name", "Cluster", "User", "Namespace", "Current");
	static final List<String> KIND_COLUMNS = List.of("Name", "Description");
	static final List<String> FILE_COLUMNS = List.of("Name", "Description");

	static final String MARKER = "nuclr.k8s.panel";
	static final String KIND = "nuclr.k8s.kind";
	static final String KIND_ROOT = "root";
	static final String KIND_CONTEXT = "context";
	static final String KIND_NAMESPACE = "namespace";
	static final String KIND_KIND = "kind";
	static final String KIND_OBJECT = "object";
	static final String KIND_POD_LOGS = "pod-logs";
	static final String KIND_DOCUMENT = "document";
	static final String KIND_TEXT = "text";

	static final String CONTEXT = "nuclr.k8s.context";
	static final String DEFAULT_NAMESPACE = "nuclr.k8s.context.namespace";
	static final String NAMESPACE = "nuclr.k8s.namespace";
	static final String OBJECT_KIND = "nuclr.k8s.object.kind";
	static final String OBJECT_NAME = "nuclr.k8s.object.name";
	static final String CONTAINERS = "nuclr.k8s.containers";
	static final String RESTARTED = "nuclr.k8s.restarted";
	static final String CONTROLLED = "nuclr.k8s.controlled";
	static final String HEALTH = "nuclr.k8s.health";
	static final String DOCUMENT = "nuclr.k8s.document";
	static final String DOCUMENT_ARGUMENT = "nuclr.k8s.document.argument";
	static final String TEXT_CONTENT = "nuclr.k8s.text";

	/** What a document row holds; fetched from the cluster only when it is opened. */
	enum Document {
		YAML,
		DESCRIBE,
		EVENTS,
		LOG,
		PREVIOUS_LOG,
		DATA
	}

	/** Fetches a document row's text. */
	@FunctionalInterface
	interface DocumentSource {
		String fetch(K8sResource document, BooleanSupplier cancelled) throws KubeException;
	}

	private static final LocalDateTime EPOCH = LocalDateTime.ofEpochSecond(0, 0, ZoneOffset.UTC);

	private transient DocumentSource source;

	private K8sResource(DocumentSource source) {
		super(null);
		this.source = source;
		getMetadata().put(MARKER, Boolean.TRUE);
		setReadable(true);
		setCreatedDateTime(EPOCH);
		setLastModifiedDateTime(EPOCH);
		setLastAccessDateTime(EPOCH);
	}

	public static K8sResource root() {
		return base(null, KIND_ROOT, ROOT_UUID, "Kubernetes", true);
	}

	static K8sResource context(KubeContext context) {
		K8sResource resource = context(context.name(), context.defaultNamespace());
		resource.getMetadata().put("Cluster", Json.dash(context.cluster()));
		resource.getMetadata().put("User", Json.dash(context.user()));
		resource.getMetadata().put("Namespace", context.defaultNamespace());
		resource.getMetadata().put("Current", context.current() ? "*" : "");
		return resource;
	}

	static K8sResource context(String context, String defaultNamespace) {
		K8sResource resource = base(null, KIND_CONTEXT, uri(context), context, true);
		resource.getMetadata().put(CONTEXT, context);
		resource.getMetadata().put(DEFAULT_NAMESPACE, defaultNamespace == null ? "default" : defaultNamespace);
		return resource;
	}

	static K8sResource namespace(String context, String defaultNamespace, String namespace) {
		K8sResource resource = base(null, KIND_NAMESPACE, uri(context, namespace), namespace, true);
		resource.getMetadata().put(CONTEXT, context);
		resource.getMetadata().put(DEFAULT_NAMESPACE, defaultNamespace);
		resource.getMetadata().put(NAMESPACE, namespace);
		return resource;
	}

	static K8sResource namespace(String context, String defaultNamespace, KubeObject namespace) {
		K8sResource resource = namespace(context, defaultNamespace, namespace.name());
		namespace.columns().forEach(resource.getMetadata()::put);
		resource.getMetadata().put(HEALTH, namespace.health().name());
		return resource;
	}

	static K8sResource kindFolder(String context, String defaultNamespace, String namespace, K8sKind kind) {
		K8sResource resource = base(null, KIND_KIND, uri(context, namespace, kind.resource()), kind.resource(), true);
		resource.getMetadata().put(CONTEXT, context);
		resource.getMetadata().put(DEFAULT_NAMESPACE, defaultNamespace);
		resource.getMetadata().put(NAMESPACE, namespace);
		resource.getMetadata().put(OBJECT_KIND, kind.name());
		resource.getMetadata().put("Description", tr("kind." + kind.resource()));
		return resource;
	}

	static K8sResource object(String context, String defaultNamespace, KubeObject object) {
		K8sKind kind = object.kind();
		K8sResource resource = base(null, KIND_OBJECT,
				uri(context, object.namespace(), kind.resource(), object.name()), object.name(), kind.folder());
		resource.getMetadata().put(CONTEXT, context);
		resource.getMetadata().put(DEFAULT_NAMESPACE, defaultNamespace);
		resource.getMetadata().put(NAMESPACE, object.namespace());
		resource.getMetadata().put(OBJECT_KIND, kind.name());
		resource.getMetadata().put(OBJECT_NAME, object.name());
		resource.getMetadata().put(CONTAINERS, String.join(",", object.containers()));
		resource.getMetadata().put(RESTARTED, String.join(",", object.restarted()));
		resource.getMetadata().put(CONTROLLED, String.valueOf(object.controlled()));
		resource.getMetadata().put(HEALTH, object.health().name());
		object.columns().forEach(resource.getMetadata()::put);
		return resource;
	}

	static K8sResource podLogs(K8sResource pod) {
		K8sResource resource = base(null, KIND_POD_LOGS, pod.getUuid() + "logs/", "logs", true);
		copyObject(pod, resource);
		resource.getMetadata().put("Description", tr("file.logs"));
		return resource;
	}

	/**
	 * A text file inside an object folder, fetched when opened.
	 *
	 * @param argument the container of a log, the key of a data value; {@code null} otherwise
	 */
	static K8sResource document(K8sResource owner, Document document, String argument, String fileName,
			String description, DocumentSource source) {
		K8sResource resource = base(source, KIND_DOCUMENT, owner.getUuid() + encode(fileName), fileName, false);
		copyObject(owner, resource);
		resource.getMetadata().put(DOCUMENT, document.name());
		if (argument != null) {
			resource.getMetadata().put(DOCUMENT_ARGUMENT, argument);
		}
		resource.getMetadata().put("Description", description == null ? "" : description);
		return resource;
	}

	/** Text already fetched, handed to the viewer so opening it never waits on the cluster. */
	static K8sResource text(String title, String fileName, String content) {
		K8sResource resource = base(null, KIND_TEXT, ROOT_UUID + "text/" + java.util.UUID.randomUUID(), fileName, false);
		resource.setFullPath(title);
		resource.getMetadata().put(TEXT_CONTENT, content == null ? "" : content);
		return resource;
	}

	/** {@code target} renamed to "..", the row that leads back up. */
	static K8sResource up(K8sResource target) {
		target.rename("..");
		return target;
	}

	/** The folder above {@code resource}, or {@code null} at the root. */
	static K8sResource parentOf(NuclrResource resource) {
		String context = context(resource);
		String defaultNamespace = resource == null ? null : resource.getMetadata(DEFAULT_NAMESPACE, "default");
		return switch (kind(resource) == null ? "" : kind(resource)) {
			case KIND_CONTEXT -> root();
			case KIND_NAMESPACE -> context(context, defaultNamespace);
			case KIND_KIND -> namespace(context, defaultNamespace, namespace(resource));
			case KIND_OBJECT -> kindFolder(context, defaultNamespace, namespace(resource), objectKind(resource));
			case KIND_POD_LOGS -> objectFolder(resource);
			default -> null;
		};
	}

	/** The object folder a pod-logs folder or a document belongs to. */
	static K8sResource objectFolder(NuclrResource inside) {
		K8sKind kind = objectKind(inside);
		var object = new KubeObject(kind, namespace(inside), objectName(inside), java.util.Map.of(),
				KubeObject.Health.HEALTHY, containers(inside), restarted(inside), controlled(inside));
		return object(context(inside), inside.getMetadata(DEFAULT_NAMESPACE, "default"), object);
	}

	@Override
	public InputStream openInputStream(OpenOption... options) throws Exception {
		if (KIND_TEXT.equals(kind(this))) {
			return new ByteArrayInputStream(getMetadata(TEXT_CONTENT, "").getBytes(StandardCharsets.UTF_8));
		}
		if (!KIND_DOCUMENT.equals(kind(this)) || source == null) {
			return super.openInputStream(options);
		}
		try {
			// An interrupt is the only cancel signal this fixed SDK signature can carry.
			String text = source.fetch(this, () -> Thread.currentThread().isInterrupted());
			return new ByteArrayInputStream((text == null ? "" : text).getBytes(StandardCharsets.UTF_8));
		} catch (KubeException e) {
			throw new IOException(e.userMessage(), e);
		}
	}

	public static boolean isK8sResource(NuclrResource resource) {
		return resource != null && resource.getMetadata(MARKER, Boolean.FALSE);
	}

	static String kind(NuclrResource resource) {
		return resource == null ? null : resource.getMetadata(KIND, (String) null);
	}

	static String context(NuclrResource resource) {
		return resource == null ? null : resource.getMetadata(CONTEXT, (String) null);
	}

	static String defaultNamespace(NuclrResource resource) {
		return resource == null ? "default" : resource.getMetadata(DEFAULT_NAMESPACE, "default");
	}

	static String namespace(NuclrResource resource) {
		return resource == null ? null : resource.getMetadata(NAMESPACE, (String) null);
	}

	static K8sKind objectKind(NuclrResource resource) {
		String name = resource == null ? null : resource.getMetadata(OBJECT_KIND, (String) null);
		if (name == null) return null;
		try {
			return K8sKind.valueOf(name);
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	static String objectName(NuclrResource resource) {
		return resource == null ? null : resource.getMetadata(OBJECT_NAME, (String) null);
	}

	static List<String> containers(NuclrResource resource) {
		String value = resource == null ? "" : resource.getMetadata(CONTAINERS, "");
		return value.isEmpty() ? List.of() : Arrays.asList(value.split(","));
	}

	/** The pod's containers that have restarted, and so have a previous run's log. */
	static List<String> restarted(NuclrResource resource) {
		String value = resource == null ? "" : resource.getMetadata(RESTARTED, "");
		return value.isEmpty() ? List.of() : Arrays.asList(value.split(","));
	}

	static boolean controlled(NuclrResource resource) {
		return resource != null && Boolean.parseBoolean(resource.getMetadata(CONTROLLED, "false"));
	}

	static Document document(NuclrResource resource) {
		String name = resource == null ? null : resource.getMetadata(DOCUMENT, (String) null);
		return name == null ? null : Document.valueOf(name);
	}

	static String documentArgument(NuclrResource resource) {
		return resource == null ? null : resource.getMetadata(DOCUMENT_ARGUMENT, (String) null);
	}

	static String uri(String... segments) {
		var uri = new StringBuilder(ROOT_UUID);
		for (String segment : segments) {
			uri.append(encode(segment)).append('/');
		}
		return uri.toString();
	}

	private static String encode(String segment) {
		return URLEncoder.encode(segment, StandardCharsets.UTF_8);
	}

	private static void copyObject(K8sResource from, K8sResource to) {
		for (String key : List.of(CONTEXT, DEFAULT_NAMESPACE, NAMESPACE, OBJECT_KIND, OBJECT_NAME, CONTAINERS,
				RESTARTED, CONTROLLED)) {
			String value = from.getMetadata(key, (String) null);
			if (value != null) {
				to.getMetadata().put(key, value);
			}
		}
	}

	private static K8sResource base(DocumentSource source, String kind, String uuid, String name, boolean folder) {
		K8sResource resource = new K8sResource(source);
		resource.setUuid(uuid);
		resource.setFullPath(uuid);
		resource.setFolder(folder);
		resource.getMetadata().put(KIND, kind);
		resource.rename(name);
		return resource;
	}

	private void rename(String name) {
		setName(name);
		getMetadata().put("Name", name);
	}
}
