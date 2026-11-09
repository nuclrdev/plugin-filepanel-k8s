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

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import dev.nuclr.platform.plugin.BaseNuclrPlugin;
import dev.nuclr.platform.plugin.FilePanelNuclrPlugin;
import dev.nuclr.platform.plugin.NuclrContextMenuItem;
import dev.nuclr.platform.plugin.NuclrMenuResource;
import dev.nuclr.platform.plugin.NuclrPluginCallback;
import dev.nuclr.platform.plugin.NuclrPluginContext;
import dev.nuclr.platform.plugin.NuclrResource;
import dev.nuclr.platform.plugin.NuclrTerminalSession;
import lombok.extern.slf4j.Slf4j;

/** Kubernetes clusters, through the user's own kubectl, presented as a FilePanel. */
@Slf4j
public final class K8sFilePanelPlugin implements FilePanelNuclrPlugin {

	public static final String PLUGIN_ID = "dev.nuclr.plugin.core.panel.k8s";

	private static final String PATH_OPENED = "filepanel.path.opened";
	private static final String VIEW = "filepanel.view";
	private static final String DELETE = "filepanel.delete";
	private static final String REFRESH = "refresh.panel";

	// The panel's Delete key is bound by the commander itself and sends its own action names,
	// so a plugin that only listens for its function-key action leaves that key doing nothing.
	private static final String HOST_DELETE = "delete";
	private static final String HOST_DELETE_PERMANENT = "delete.permanent";

	private static final String LOGS = "k8s.pod.logs";
	private static final String SCALE = "k8s.scale";
	private static final String RESTART = "k8s.restart";

	private final String uuid = UUID.randomUUID().toString();
	private final KubeService service;
	private final ProtectedContexts protection;
	private NuclrPluginContext context;
	private volatile NuclrResource currentResource = K8sResource.root();
	private volatile List<KubeContext> knownContexts = List.of();
	private volatile boolean focused;
	private volatile Thread discoveryThread;

	public K8sFilePanelPlugin() {
		this(new CliKubeService(), ProtectedContexts.fromEnvironment());
	}

	K8sFilePanelPlugin(KubeService service, ProtectedContexts protection) {
		this.service = service;
		this.protection = protection;
	}

	@Override
	public String uuid() {
		return uuid;
	}

	@Override
	public void preinit(NuclrPluginContext context) {
		if (context != null) Messages.use(context.getLocale());
		this.context = context;
		this.currentResource = K8sResource.root();
		log.info("Kubernetes file panel plugin loaded");
	}

	@Override
	public void init() {
		// The drive menu lists each context, but it is built on the EDT and cannot wait for
		// kubectl; the contexts are read once here, in the background, and silently skipped if
		// kubectl is missing.
		discoveryThread = Thread.ofVirtual().name("nuclr-k8s-contexts").start(() -> {
			try {
				knownContexts = service.contexts(() -> Thread.currentThread().isInterrupted());
			} catch (KubeException e) {
				log.info("Kubernetes contexts not available: {}", e.getMessage());
			}
		});
	}

	@Override
	public NuclrPluginContext getContext() {
		return context;
	}

	@Override
	public void unload() {
		Thread discovery = discoveryThread;
		if (discovery != null) {
			discovery.interrupt();
		}
		service.close();
		context = null;
		log.info("Kubernetes file panel plugin unloaded");
	}

	@Override
	public void closeResource() {
		// Listings are cached for a few seconds only; nothing is held open between folders.
	}

	@Override
	public boolean onFocusGained() {
		focused = true;
		return true;
	}

	@Override
	public void onFocusLost() {
		focused = false;
	}

	@Override
	public boolean isFocused() {
		return focused;
	}

	@Override
	public NuclrResource getCurrentResource() {
		return currentResource;
	}

	@Override
	public boolean supports(NuclrResource resource) {
		return K8sResource.isK8sResource(resource);
	}

	@Override
	public MenuItemsHolder getPluginMenuItems() {
		var items = new ArrayList<MenuItem>();
		items.add(menuItem("Kubernetes", K8sResource.root()));
		for (KubeContext known : knownContexts) {
			items.add(menuItem("k8s: " + known.name(), K8sResource.context(known)));
		}
		var holder = new MenuItemsHolder();
		holder.setTitle(tr("menu.title"));
		holder.setMenuItems(List.copyOf(items));
		return holder;
	}

	private static MenuItem menuItem(String text, K8sResource path) {
		var item = new MenuItem();
		item.setText(text);
		item.setUuid(path.getUuid());
		item.setPath(path);
		return item;
	}

	// ---------------------------------------------------------------- listing

	@Override
	public NuclrResourceData openResource(NuclrResource resourceToOpen, AtomicBoolean cancelled) {
		return openResource(resourceToOpen, cancelled, null);
	}

	@Override
	public NuclrResourceData openResource(NuclrResource resourceToOpen, AtomicBoolean cancelled, EntrySink sink) {
		if (resourceToOpen == null || !supports(resourceToOpen) || cancelled(cancelled)) {
			return null;
		}
		BooleanSupplier cancellation = cancellation(cancelled);
		try {
			return switch (K8sResource.kind(resourceToOpen)) {
				case K8sResource.KIND_ROOT -> listContexts(cancellation, sink);
				case K8sResource.KIND_CONTEXT -> listNamespaces(resourceToOpen, cancellation, sink);
				case K8sResource.KIND_NAMESPACE -> listKinds(resourceToOpen, sink);
				case K8sResource.KIND_KIND -> listObjects(resourceToOpen, cancellation, sink);
				case K8sResource.KIND_OBJECT -> listObject(resourceToOpen, cancellation, sink);
				case K8sResource.KIND_POD_LOGS -> listPodLogs(resourceToOpen, sink);
				default -> null;
			};
		} catch (KubeException e) {
			if (e.kind() != KubeException.Kind.CANCELLED) {
				log.warn("Kubernetes listing failed: {}", e.getMessage());
				K8sDialogs.error("Kubernetes", e);
			}
			return onlyUp(resourceToOpen, sink);
		} catch (IllegalArgumentException e) {
			log.warn("Kubernetes listing refused: {}", e.getMessage());
			return onlyUp(resourceToOpen, sink);
		}
	}

	private NuclrResourceData listContexts(BooleanSupplier cancelled, EntrySink sink) throws KubeException {
		currentResource = K8sResource.root();
		List<KubeContext> contexts = service.contexts(cancelled);
		knownContexts = contexts;
		NuclrResourceData data = data(K8sResource.CONTEXT_COLUMNS, sink);
		for (KubeContext entry : contexts) {
			add(data, sink, K8sResource.context(entry));
		}
		if (contexts.isEmpty()) {
			K8sDialogs.info("Kubernetes", tr("contexts.none"));
		}
		return data;
	}

	/**
	 * The namespaces of a context.
	 *
	 * <p>Locked-down clusters often refuse {@code list namespaces} to the very users they let work
	 * inside one. Rather than leaving them in an empty folder, the panel then offers the context's
	 * own namespace, plus any the user pinned with {@code nuclr.k8s.namespaces}.
	 */
	private NuclrResourceData listNamespaces(NuclrResource folder, BooleanSupplier cancelled, EntrySink sink)
			throws KubeException {
		String kubeContext = K8sResource.context(folder);
		String defaultNamespace = K8sResource.defaultNamespace(folder);
		currentResource = K8sResource.context(kubeContext, defaultNamespace);
		NuclrResourceData data = data(K8sKind.NAMESPACES.columns(), sink);
		add(data, sink, K8sResource.up(K8sResource.root()));
		try {
			for (KubeObject namespace : service.namespaces(kubeContext, cancelled)) {
				add(data, sink, K8sResource.namespace(kubeContext, defaultNamespace, namespace));
			}
		} catch (KubeException e) {
			if (e.kind() != KubeException.Kind.FORBIDDEN) {
				throw e;
			}
			log.info("Listing namespaces is forbidden in {}; offering the known ones", kubeContext);
			for (String namespace : fallbackNamespaces(defaultNamespace)) {
				add(data, sink, K8sResource.namespace(kubeContext, defaultNamespace, namespace));
			}
		}
		return data;
	}

	static List<String> fallbackNamespaces(String defaultNamespace) {
		var namespaces = new ArrayList<String>();
		namespaces.add(defaultNamespace);
		String pinned = System.getProperty("nuclr.k8s.namespaces", System.getenv().getOrDefault("NUCLR_K8S_NAMESPACES", ""));
		for (String namespace : pinned.split(",")) {
			String trimmed = namespace.strip();
			if (!trimmed.isEmpty() && !namespaces.contains(trimmed)) {
				namespaces.add(trimmed);
			}
		}
		return List.copyOf(namespaces);
	}

	private NuclrResourceData listKinds(NuclrResource folder, EntrySink sink) {
		String kubeContext = K8sResource.context(folder);
		String defaultNamespace = K8sResource.defaultNamespace(folder);
		String namespace = K8sResource.namespace(folder);
		currentResource = K8sResource.namespace(kubeContext, defaultNamespace, namespace);
		NuclrResourceData data = data(K8sResource.KIND_COLUMNS, sink);
		add(data, sink, K8sResource.up(K8sResource.context(kubeContext, defaultNamespace)));
		for (K8sKind kind : K8sKind.namespacedKinds()) {
			add(data, sink, K8sResource.kindFolder(kubeContext, defaultNamespace, namespace, kind));
		}
		return data;
	}

	private NuclrResourceData listObjects(NuclrResource folder, BooleanSupplier cancelled, EntrySink sink)
			throws KubeException {
		String kubeContext = K8sResource.context(folder);
		String defaultNamespace = K8sResource.defaultNamespace(folder);
		String namespace = K8sResource.namespace(folder);
		K8sKind kind = K8sResource.objectKind(folder);
		currentResource = K8sResource.kindFolder(kubeContext, defaultNamespace, namespace, kind);
		List<KubeObject> objects = service.list(kubeContext, namespace, kind, cancelled);
		NuclrResourceData data = data(kind.columns(), sink);
		add(data, sink, K8sResource.up(K8sResource.namespace(kubeContext, defaultNamespace, namespace)));
		for (KubeObject object : objects) {
			if (cancelled.getAsBoolean()) break;
			add(data, sink, K8sResource.object(kubeContext, defaultNamespace, object));
		}
		return data;
	}

	/** Inside a pod: its documents and logs. Inside a ConfigMap or Secret: one file per key. */
	private NuclrResourceData listObject(NuclrResource folder, BooleanSupplier cancelled, EntrySink sink)
			throws KubeException {
		K8sResource object = K8sResource.objectFolder(folder);
		currentResource = object;
		NuclrResourceData data = data(K8sResource.FILE_COLUMNS, sink);
		add(data, sink, K8sResource.up(K8sResource.parentOf(object)));
		K8sKind kind = K8sResource.objectKind(object);
		if (kind == K8sKind.PODS) {
			String name = K8sResource.objectName(object);
			add(data, sink, K8sResource.document(object, K8sResource.Document.YAML, null, name + ".yaml",
					tr("file.yaml"), this::fetch));
			add(data, sink, K8sResource.document(object, K8sResource.Document.DESCRIBE, null, "describe.txt",
					tr("file.describe"), this::fetch));
			add(data, sink, K8sResource.document(object, K8sResource.Document.EVENTS, null, "events.log",
					tr("file.events"), this::fetch));
			add(data, sink, K8sResource.podLogs(object));
		} else if (kind == K8sKind.CONFIGMAPS || kind == K8sKind.SECRETS) {
			for (String key : service.dataKeys(K8sResource.context(object), K8sResource.namespace(object), kind,
					K8sResource.objectName(object), cancelled)) {
				add(data, sink, K8sResource.document(object, K8sResource.Document.DATA, key, key,
						kind == K8sKind.SECRETS ? tr("file.secret.value") : tr("file.config.value"), this::fetch));
			}
		}
		return data;
	}

	private NuclrResourceData listPodLogs(NuclrResource folder, EntrySink sink) {
		K8sResource pod = K8sResource.objectFolder(folder);
		K8sResource logs = K8sResource.podLogs(pod);
		currentResource = logs;
		NuclrResourceData data = data(K8sResource.FILE_COLUMNS, sink);
		add(data, sink, K8sResource.up(K8sResource.objectFolder(folder)));
		List<String> restarted = K8sResource.restarted(pod);
		for (String container : K8sResource.containers(pod)) {
			add(data, sink, K8sResource.document(logs, K8sResource.Document.LOG, container, container + ".log",
					tr("file.log", container), this::fetch));
			// Only a container that restarted has a previous run; asking for any other makes kubectl fail.
			if (restarted.contains(container)) {
				add(data, sink, K8sResource.document(logs, K8sResource.Document.PREVIOUS_LOG, container,
						container + ".previous.log", tr("file.log.previous", container), this::fetch));
			}
		}
		return data;
	}

	private NuclrResourceData onlyUp(NuclrResource attempted, EntrySink sink) {
		NuclrResourceData data = data(List.of("Name"), sink);
		K8sResource parent = K8sResource.parentOf(attempted);
		if (parent != null) {
			add(data, sink, K8sResource.up(parent));
		}
		return data;
	}

	/** The text of a document row, from the cluster. */
	String fetch(K8sResource document, BooleanSupplier cancelled) throws KubeException {
		String kubeContext = K8sResource.context(document);
		String namespace = K8sResource.namespace(document);
		K8sKind kind = K8sResource.objectKind(document);
		String name = K8sResource.objectName(document);
		String argument = K8sResource.documentArgument(document);
		return switch (K8sResource.document(document)) {
			case YAML -> service.yaml(kubeContext, namespace, kind, name, cancelled);
			case DESCRIBE -> service.describe(kubeContext, namespace, kind, name, cancelled);
			case EVENTS -> service.podEvents(kubeContext, namespace, name, cancelled);
			case LOG -> service.logs(kubeContext, namespace, name, argument, false, cancelled);
			case PREVIOUS_LOG -> service.logs(kubeContext, namespace, name, argument, true, cancelled);
			case DATA -> service.dataValue(kubeContext, namespace, kind, name, argument, cancelled);
		};
	}

	// ---------------------------------------------------------------- commands

	@Override
	public List<NuclrMenuResource> menuItems(NuclrResource resource) {
		var items = new ArrayList<NuclrMenuResource>();
		String kind = K8sResource.kind(resource);
		if (K8sResource.KIND_OBJECT.equals(kind)) {
			K8sActions actions = actionsFor(resource);
			items.add(menu(tr("key.view"), "F3", VIEW));
			if (actions.logs()) items.add(menu(tr("key.logs"), "Shift+F3", LOGS));
			if (actions.scale()) items.add(menu(tr("key.scale"), "Shift+F5", SCALE));
			if (actions.restart()) items.add(menu(tr("key.restart"), "Shift+F7", RESTART));
			if (actions.delete()) items.add(menu(tr("key.delete"), "F8", DELETE));
		} else if (K8sResource.KIND_DOCUMENT.equals(kind)) {
			items.add(menu(tr("key.view"), "F3", VIEW));
		}
		items.add(menu(tr("key.sort.name"), "Ctrl+F3", "filepanel.sort:name:Name"));
		items.add(menu(tr("key.sort"), "Ctrl+F12", "filepanel.sort:dialog"));
		return items;
	}

	@Override
	public List<NuclrContextMenuItem> contextMenuItems(NuclrResource focusedResource,
			List<NuclrResource> selectedResources) {
		String kind = K8sResource.kind(focusedResource);
		if (K8sResource.KIND_DOCUMENT.equals(kind)) {
			return List.of(action(tr("context.view"), VIEW, "view", true, false));
		}
		if (!K8sResource.KIND_OBJECT.equals(kind)) {
			return List.of();
		}
		K8sActions actions = actionsFor(focusedResource);
		var items = new ArrayList<NuclrContextMenuItem>();
		items.add(action(tr("context.view"), VIEW, "view", true, false));
		if (actions.logs()) items.add(action(tr("context.logs"), LOGS, "view", true, false));
		if (actions.scale() || actions.restart()) items.add(NuclrContextMenuItem.separator());
		if (actions.scale()) items.add(action(tr("context.scale"), SCALE, "refresh", true, false));
		if (actions.restart()) items.add(action(restartLabel(focusedResource), RESTART, "refresh", true, false));
		if (actions.delete()) {
			items.add(NuclrContextMenuItem.separator());
			items.add(action(tr("context.delete"), DELETE, "delete", true, true));
		}
		return items;
	}

	private K8sActions actionsFor(NuclrResource object) {
		return K8sActions.forKind(K8sResource.objectKind(object),
				protection.isReadOnly(K8sResource.context(object)), K8sResource.controlled(object));
	}

	private static String restartLabel(NuclrResource object) {
		return K8sResource.objectKind(object) == K8sKind.PODS ? tr("context.recreate") : tr("context.restart");
	}

	/**
	 * {@inheritDoc}
	 *
	 * <p>Commander dispatches every one of these on the event dispatch thread. Nothing that talks
	 * to the cluster runs here directly: each action asks the user whatever it must, then hands the
	 * kubectl work to {@link K8sProgress}, which runs it behind a cancellable dialog.
	 */
	@Override
	public void act(BaseNuclrPlugin other, String actionType, List<NuclrResource> selectedResources,
			NuclrResource focusedResource, Map<String, Object> data, NuclrPluginCallback callback) {

		switch (actionType) {
			case PATH_OPENED -> {
				if (focusedResource != null && !focusedResource.isFolder()) view(focusedResource);
			}
			case VIEW -> view(focusedResource);
			case LOGS -> logs(focusedResource);
			case SCALE -> scale(focusedResource, data);
			case RESTART -> restart(selectedResources, focusedResource, data);
			case DELETE, HOST_DELETE, HOST_DELETE_PERMANENT -> delete(selectedResources, focusedResource, data);
			case REFRESH -> service.invalidate();
			default -> log.debug("Kubernetes panel ignoring action [{}]", actionType);
		}
	}

	private void view(NuclrResource resource) {
		String kind = K8sResource.kind(resource);
		if (K8sResource.KIND_DOCUMENT.equals(kind)) {
			viewFetched((K8sResource) resource, resource.getName());
		} else if (K8sResource.KIND_OBJECT.equals(kind)) {
			K8sResource object = K8sResource.objectFolder(resource);
			viewFetched(K8sResource.document(object, K8sResource.Document.YAML, null,
					K8sResource.objectName(object) + ".yaml", "", this::fetch), resource.getName() + ".yaml");
		}
	}

	private void logs(NuclrResource pod) {
		if (K8sResource.objectKind(pod) != K8sKind.PODS || !K8sResource.KIND_OBJECT.equals(K8sResource.kind(pod))) {
			return;
		}
		List<String> containers = K8sResource.containers(pod);
		if (containers.isEmpty()) {
			return;
		}
		K8sResource logsFolder = K8sResource.podLogs(K8sResource.objectFolder(pod));
		String container = containers.getFirst();
		viewFetched(K8sResource.document(logsFolder, K8sResource.Document.LOG, container, container + ".log", "",
				this::fetch), pod.getName() + "-" + container + ".log");
	}

	/** Fetch a document behind the progress dialog, then show it in Commander's viewer. */
	private void viewFetched(K8sResource document, String fileName) {
		var text = new AtomicReference<String>();
		if (background(tr("op.view"), cancelled -> text.set(fetch(document, cancelled)))) {
			NuclrPluginContext current = context;
			if (current != null) {
				current.getEventBus().emit("mainpanel.view",
						Map.of("resource", K8sResource.text(location(document), fileName, text.get())), null);
			}
		}
	}

	private void scale(NuclrResource object, Map<String, Object> data) {
		if (!actionsFor(object).scale() || !K8sResource.KIND_OBJECT.equals(K8sResource.kind(object))) {
			return;
		}
		String ready = object.getMetadata("Ready", "0/0");
		String desired = ready.contains("/") ? ready.substring(ready.indexOf('/') + 1) : "1";
		String answer = K8sDialogs.prompt(tr("scale.title"), tr("scale.message", object.getName()), desired);
		if (answer == null) {
			return;
		}
		int replicas;
		try {
			replicas = Integer.parseInt(answer.strip());
		} catch (NumberFormatException e) {
			replicas = -1;
		}
		if (replicas < 0) {
			K8sDialogs.error(tr("scale.title"), tr("scale.invalid", answer.strip()));
			return;
		}
		String kubeContext = K8sResource.context(object);
		if (protection.isProtected(kubeContext) && !K8sDialogs.confirmTyped(tr("scale.title"),
				tr("scale.confirm", object.getName(), String.valueOf(replicas), kubeContext), kubeContext)) {
			return;
		}
		int count = replicas;
		if (background(tr("scale.title"), cancelled -> service.scale(kubeContext, K8sResource.namespace(object),
				K8sResource.objectKind(object), K8sResource.objectName(object), count, cancelled))) {
			requestRefresh(data);
		}
	}

	private void restart(List<NuclrResource> selectedResources, NuclrResource focusedResource,
			Map<String, Object> data) {
		List<NuclrResource> targets = targets(selectedResources, focusedResource).stream()
				.filter(target -> actionsFor(target).restart()).toList();
		if (targets.isEmpty()) {
			return;
		}
		String title = restartLabel(targets.getFirst());
		if (!confirmWrite(title, tr("restart.confirm", title, list(targets)), title, targets)) {
			return;
		}
		runAll(title, this::restartOne, targets, data);
	}

	private void restartOne(NuclrResource target, BooleanSupplier cancelled) throws KubeException {
		K8sKind kind = K8sResource.objectKind(target);
		if (kind == K8sKind.PODS) {
			// A controller replaces a deleted pod; that is what "recreate" means for a pod.
			service.delete(K8sResource.context(target), K8sResource.namespace(target), kind,
					K8sResource.objectName(target), cancelled);
		} else {
			service.rolloutRestart(K8sResource.context(target), K8sResource.namespace(target), kind,
					K8sResource.objectName(target), cancelled);
		}
	}

	private void delete(List<NuclrResource> selectedResources, NuclrResource focusedResource,
			Map<String, Object> data) {
		List<NuclrResource> targets = targets(selectedResources, focusedResource).stream()
				.filter(target -> actionsFor(target).delete()).toList();
		if (targets.isEmpty()) {
			return;
		}
		String message = (targets.size() == 1 ? tr("delete.confirm.one") : tr("delete.confirm.many"))
				+ System.lineSeparator() + list(targets);
		if (!confirmWrite(tr("delete.title"), message, tr("dialog.delete"), targets)) {
			return;
		}
		runAll(tr("delete.title"), (target, cancelled) -> service.delete(K8sResource.context(target),
				K8sResource.namespace(target), K8sResource.objectKind(target), K8sResource.objectName(target),
				cancelled), targets, data);
	}

	/**
	 * Ask before a write: a protected context wants its name typed, any other a plain confirmation
	 * with Cancel as the default.
	 */
	private boolean confirmWrite(String title, String message, String action, List<NuclrResource> targets) {
		String kubeContext = K8sResource.context(targets.getFirst());
		if (protection.isReadOnly(kubeContext)) {
			K8sDialogs.info(title, tr("readonly.refused", kubeContext));
			return false;
		}
		if (protection.isProtected(kubeContext)) {
			return K8sDialogs.confirmTyped(title, message, kubeContext);
		}
		return K8sDialogs.confirmDestructive(title, message, action);
	}

	/** One write applied to one object; package-private so tests can drive {@link #applyToAll}. */
	@FunctionalInterface
	interface ObjectOperation {
		void apply(NuclrResource target, BooleanSupplier cancelled) throws KubeException;
	}

	private void runAll(String title, ObjectOperation operation, List<NuclrResource> targets,
			Map<String, Object> data) {
		var failures = new ArrayList<String>();
		K8sProgress.run(title, progress -> failures.addAll(applyToAll(operation, targets,
				K8sProgress.cancellation(progress), progress::onStart)));
		requestRefresh(data);
		if (!failures.isEmpty()) {
			K8sDialogs.error(title, String.join(System.lineSeparator() + System.lineSeparator(), failures));
		}
	}

	/**
	 * Apply one write to every target, carrying on past the ones the cluster refuses, and collect
	 * the failures so the user sees them together once instead of one dialog per object.
	 *
	 * @param announce receives a line of progress per target; may be {@code null}
	 * @return one message per object the write failed for, in the order they were tried
	 */
	List<String> applyToAll(ObjectOperation operation, List<NuclrResource> targets, BooleanSupplier cancelled,
			Consumer<String> announce) {
		var failures = new ArrayList<String>();
		for (NuclrResource target : targets) {
			if (cancelled != null && cancelled.getAsBoolean()) {
				break;
			}
			if (announce != null) {
				announce.accept(target.getName());
			}
			try {
				operation.apply(target, cancelled);
				log.info("Kubernetes write completed for {}/{}", K8sResource.namespace(target), target.getName());
			} catch (KubeException e) {
				if (e.kind() == KubeException.Kind.CANCELLED) {
					break;
				}
				log.warn("Kubernetes write failed for {}: {}", target.getName(), e.getMessage());
				failures.add(target.getName() + " - " + e.userMessage());
			} catch (IllegalArgumentException e) {
				failures.add(target.getName() + " - " + e.getMessage());
			}
		}
		return List.copyOf(failures);
	}

	/** The objects an action applies to: the selection when there is one, else the focused row. */
	static List<NuclrResource> targets(List<NuclrResource> selectedResources, NuclrResource focusedResource) {
		List<NuclrResource> candidates = selectedResources != null && !selectedResources.isEmpty()
				? selectedResources : focusedResource == null ? List.of() : List.of(focusedResource);
		return candidates.stream()
				.filter(resource -> K8sResource.KIND_OBJECT.equals(K8sResource.kind(resource)))
				.toList();
	}

	private static String list(List<NuclrResource> targets) {
		var names = new StringBuilder();
		for (NuclrResource target : targets) {
			names.append(System.lineSeparator()).append(target.getName());
		}
		return names.toString();
	}

	@FunctionalInterface
	private interface KubeWork {
		void run(BooleanSupplier cancelled) throws KubeException;
	}

	/**
	 * Run cluster work behind a progress dialog, reporting any failure once that dialog has closed.
	 *
	 * @return {@code true} when the work completed without an error
	 */
	private boolean background(String title, KubeWork work) {
		var failure = new AtomicReference<KubeException>();
		K8sProgress.run(title, progress -> {
			try {
				work.run(K8sProgress.cancellation(progress));
			} catch (KubeException e) {
				failure.set(e);
			} catch (IllegalArgumentException e) {
				failure.set(new KubeException(KubeException.Kind.COMMAND_FAILED, e.getMessage(), e));
			}
		});
		KubeException error = failure.get();
		if (error == null) {
			return true;
		}
		if (error.kind() != KubeException.Kind.CANCELLED) {
			log.warn("Kubernetes {} failed: {}", title, error.getMessage());
			K8sDialogs.error(title, error);
		}
		return false;
	}

	private void requestRefresh(Map<String, Object> data) {
		service.invalidate();
		if (data != null) data.put("result.refresh", true);
		NuclrPluginContext current = context;
		if (current != null) {
			current.getEventBus().emit("refresh.plugin.file.panel", Map.of("plugin.uuid", uuid), null);
		}
	}

	// ---------------------------------------------------------------- shell

	/**
	 * Ctrl+O inside a pod opens a shell in its container; anywhere else the commander's own local
	 * shell, where kubectl is at hand.
	 */
	@Override
	public NuclrTerminalSession openTerminal(NuclrResource cwd, int columns, int rows) throws IOException {
		if (K8sResource.objectKind(cwd) != K8sKind.PODS || K8sResource.objectName(cwd) == null) {
			return null;
		}
		List<String> containers = K8sResource.containers(cwd);
		String container = K8sResource.documentArgument(cwd) != null ? K8sResource.documentArgument(cwd)
				: containers.isEmpty() ? null : containers.getFirst();
		if (container == null) {
			return null;
		}
		String kubeContext = K8sResource.context(cwd);
		String pod = K8sResource.objectName(cwd);
		if (protection.isReadOnly(kubeContext)) {
			K8sDialogs.info(tr("shell.title"), tr("readonly.refused", kubeContext));
			throw new IOException(tr("readonly.refused", kubeContext));
		}
		if (protection.isProtected(kubeContext)
				&& !K8sDialogs.confirmTyped(tr("shell.title"), tr("shell.confirm", pod, container), kubeContext)) {
			throw new IOException(tr("error.cancelled"));
		}
		try {
			return PodTerminal.start(service.shellCommand(kubeContext, K8sResource.namespace(cwd), pod, container),
					pod + "/" + container, columns, rows);
		} catch (IOException | RuntimeException e) {
			log.warn("Could not open a shell in {}/{}: {}", pod, container, e.getMessage());
			K8sDialogs.error(tr("shell.title"), tr("shell.failed", pod, e.getMessage()));
			throw e instanceof IOException io ? io : new IOException(e.getMessage(), e);
		}
	}

	// ---------------------------------------------------------------- captions

	@Override
	public String getCurrentLocationDisplayText() {
		return location(currentResource);
	}

	/** {@code k8s: <context> / <namespace> / <kind> / <name>}, as far as the resource goes. */
	String location(NuclrResource resource) {
		String kubeContext = K8sResource.context(resource);
		if (kubeContext == null) {
			return "Kubernetes";
		}
		var location = new StringBuilder("k8s: ").append(kubeContext);
		String namespace = K8sResource.namespace(resource);
		if (namespace != null) location.append(" / ").append(namespace);
		K8sKind kind = K8sResource.objectKind(resource);
		if (kind != null) location.append(" / ").append(kind.resource());
		String name = K8sResource.objectName(resource);
		if (name != null) location.append(" / ").append(name);
		if (protection.isReadOnly(kubeContext)) {
			location.append("  [").append(tr("location.readonly")).append(']');
		} else if (protection.isProtected(kubeContext)) {
			location.append("  [").append(tr("location.protected")).append(']');
		}
		return location.toString();
	}

	@Override
	public String getWindowTitle() {
		return getCurrentLocationDisplayText();
	}

	@Override
	public String getSelectionSummaryText(List<NuclrResource> selectedResources) {
		if (selectedResources == null || selectedResources.isEmpty()) return getCurrentLocationDisplayText();
		if (selectedResources.size() == 1) {
			NuclrResource only = selectedResources.getFirst();
			String status = only.getMetadata("Status", "");
			return status.isEmpty() ? only.getName() : only.getName() + "   " + status;
		}
		return tr("summary.items", String.valueOf(selectedResources.size()));
	}

	// ---------------------------------------------------------------- helpers

	private static NuclrResourceData data(List<String> columns, EntrySink sink) {
		var data = new NuclrResourceData();
		data.setColumnNames(columns);
		if (sink != null) sink.columns(columns);
		return data;
	}

	private static void add(NuclrResourceData data, EntrySink sink, NuclrResource resource) {
		data.getEntries().add(resource);
		if (sink != null) sink.add(resource);
	}

	private static NuclrMenuResource menu(String name, String key, String action) {
		return new NuclrMenuResource(name, key, action);
	}

	private static NuclrContextMenuItem action(String label, String action, String icon,
			boolean enabled, boolean destructive) {
		return NuclrContextMenuItem.builder().label(label).actionType(action).iconKey(icon)
				.enabled(enabled).destructive(destructive).build();
	}

	private static boolean cancelled(AtomicBoolean cancelled) {
		return Thread.currentThread().isInterrupted() || cancelled != null && cancelled.get();
	}

	private static BooleanSupplier cancellation(AtomicBoolean cancelled) {
		return () -> cancelled(cancelled);
	}
}
