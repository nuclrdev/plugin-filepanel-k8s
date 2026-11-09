package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import dev.nuclr.platform.plugin.NuclrMenuResource;
import dev.nuclr.platform.plugin.NuclrResource;

class K8sFilePanelPluginTest {

	private static final ProtectedContexts DEFAULTS = new ProtectedContexts(ProtectedContexts.DEFAULT_PROTECTED, "");

	private static K8sResource object(K8sKind kind, String name) {
		return K8sResource.object("dev", "default", FakeKubeService.object(kind, "shop", name));
	}

	private static List<String> names(FilePanelData data) {
		return data.entries.stream().map(NuclrResource::getName).toList();
	}

	/** The rows a listing produced, read through the same sink Commander uses. */
	private record FilePanelData(List<String> columns, List<NuclrResource> entries) {
	}

	private static FilePanelData open(K8sFilePanelPlugin plugin, NuclrResource folder) {
		var columns = new ArrayList<String>();
		var entries = new ArrayList<NuclrResource>();
		plugin.openResource(folder, new AtomicBoolean(), new dev.nuclr.platform.plugin.FilePanelNuclrPlugin.EntrySink() {
			@Override
			public void columns(List<String> names) {
				columns.addAll(names);
			}

			@Override
			public void add(NuclrResource entry) {
				entries.add(entry);
			}
		});
		return new FilePanelData(columns, entries);
	}

	@Test
	void browsesFromContextsDownToAPodsLogs() {
		var plugin = new K8sFilePanelPlugin(new FakeKubeService(Set.of()), DEFAULTS);

		FilePanelData contexts = open(plugin, K8sResource.root());
		assertEquals(List.of("dev", "prod-eu"), names(contexts));
		assertEquals(K8sResource.CONTEXT_COLUMNS, contexts.columns());

		FilePanelData namespaces = open(plugin, contexts.entries().get(0));
		assertEquals(List.of("..", "default", "payments"), names(namespaces));

		FilePanelData kinds = open(plugin, namespaces.entries().get(1));
		assertEquals("..", kinds.entries().getFirst().getName());
		assertTrue(names(kinds).contains("pods"));
		assertTrue(names(kinds).contains("deployments"));

		NuclrResource podsFolder = kinds.entries().stream().filter(row -> "pods".equals(row.getName())).findFirst()
				.orElseThrow();
		FilePanelData pods = open(plugin, podsFolder);
		assertEquals(List.of("..", "web", "worker"), names(pods));
		assertEquals(K8sKind.PODS.columns(), pods.columns());

		FilePanelData pod = open(plugin, pods.entries().get(1));
		assertEquals(List.of("..", "web.yaml", "describe.txt", "events.log", "logs"), names(pod));

		FilePanelData logs = open(plugin, pod.entries().get(4));
		// Only "app" restarted, so only it has a previous run.
		assertEquals(List.of("..", "app.log", "app.previous.log", "sidecar.log"), names(logs));
		assertEquals("k8s: dev / default / pods / web", plugin.getCurrentLocationDisplayText());
		plugin.unload();
	}

	@Test
	void documentsAreFetchedFromTheService() throws Exception {
		var plugin = new K8sFilePanelPlugin(new FakeKubeService(Set.of()), DEFAULTS);
		FilePanelData logs = open(plugin, K8sResource.podLogs(object(K8sKind.PODS, "web")));
		K8sResource previous = (K8sResource) logs.entries().get(2);
		assertEquals("previous log of web/app", plugin.fetch(previous, () -> false));

		FilePanelData secret = open(plugin, object(K8sKind.SECRETS, "db"));
		assertEquals(List.of("..", "password", "user"), names(secret));
		assertEquals("value of password", plugin.fetch((K8sResource) secret.entries().get(1), () -> false));
		plugin.unload();
	}

	@Test
	void aClusterThatHidesItsNamespacesStillOffersTheContextsOwn() {
		var service = new FakeKubeService(Set.of());
		service.namespacesForbidden = true;
		var plugin = new K8sFilePanelPlugin(service, DEFAULTS);

		FilePanelData namespaces = open(plugin, K8sResource.context("prod-eu", "payments"));

		assertEquals(List.of("..", "payments"), names(namespaces));
		assertEquals("k8s: prod-eu  [protected]", plugin.getCurrentLocationDisplayText());
		plugin.unload();
	}

	@Test
	void oneRefusedWriteDoesNotAbandonTheRestOfTheSelection() {
		var service = new FakeKubeService(Set.of("worker"));
		var plugin = new K8sFilePanelPlugin(service, DEFAULTS);
		List<NuclrResource> targets = List.of(object(K8sKind.DEPLOYMENTS, "web"), object(K8sKind.DEPLOYMENTS, "worker"),
				object(K8sKind.DEPLOYMENTS, "api"));

		List<String> failures = plugin.applyToAll((target, cancelled) -> service.delete(K8sResource.context(target),
				K8sResource.namespace(target), K8sResource.objectKind(target), K8sResource.objectName(target),
				cancelled), targets, () -> false, null);

		assertEquals(List.of("delete:dev:deployments/web", "delete:dev:deployments/worker",
				"delete:dev:deployments/api"), service.calls);
		assertEquals(1, failures.size());
		assertTrue(failures.getFirst().startsWith("worker - "));
		plugin.unload();
	}

	@Test
	void writesStopWhenTheUserCancels() {
		var service = new FakeKubeService(Set.of());
		var plugin = new K8sFilePanelPlugin(service, DEFAULTS);
		boolean[] cancelAfterFirst = { false };

		plugin.applyToAll((target, cancelled) -> service.rolloutRestart("dev", "shop", K8sKind.DEPLOYMENTS,
				target.getName(), cancelled), List.of(object(K8sKind.DEPLOYMENTS, "a"), object(K8sKind.DEPLOYMENTS, "b")),
				() -> {
					boolean cancelled = cancelAfterFirst[0];
					cancelAfterFirst[0] = true;
					return cancelled;
				}, null);

		assertEquals(List.of("restart:dev:deployments/a"), service.calls);
		plugin.unload();
	}

	@Test
	void theKeyBarOffersOnlyWhatTheRowAndContextAllow() {
		var plugin = new K8sFilePanelPlugin(new FakeKubeService(Set.of()), new ProtectedContexts("", "dev"));
		List<String> readOnly = plugin.menuItems(object(K8sKind.DEPLOYMENTS, "web")).stream()
				.map(NuclrMenuResource::getName).toList();
		assertTrue(readOnly.contains("View"));
		assertTrue(!readOnly.contains("Delete") && !readOnly.contains("Scale"));

		var writable = new K8sFilePanelPlugin(new FakeKubeService(Set.of()), DEFAULTS);
		List<String> keys = writable.menuItems(object(K8sKind.PODS, "web")).stream()
				.map(NuclrMenuResource::getName).toList();
		assertTrue(keys.containsAll(List.of("View", "Logs", "Restart", "Delete")));
		assertTrue(!keys.contains("Scale"));
		plugin.unload();
		writable.unload();
	}

	@Test
	void selectionWinsOverTheFocusedRowAndOnlyObjectsCount() {
		NuclrResource focused = object(K8sKind.PODS, "web");
		List<NuclrResource> selection = List.of(object(K8sKind.PODS, "a"), K8sResource.root(), object(K8sKind.PODS, "b"));
		assertEquals(List.of("a", "b"), K8sFilePanelPlugin.targets(selection, focused).stream()
				.map(NuclrResource::getName).toList());
		assertEquals(List.of("web"), K8sFilePanelPlugin.targets(List.of(), focused).stream()
				.map(NuclrResource::getName).toList());
	}

	@Test
	void ctrlOOutsideAPodKeepsTheLocalShell() throws Exception {
		var plugin = new K8sFilePanelPlugin(new FakeKubeService(Set.of()), DEFAULTS);
		assertNull(plugin.openTerminal(K8sResource.root(), 80, 24));
		assertNull(plugin.openTerminal(object(K8sKind.DEPLOYMENTS, "web"), 80, 24));
		plugin.unload();
	}

	@Test
	void unloadStopsTheService() {
		var service = new FakeKubeService(Set.of());
		new K8sFilePanelPlugin(service, DEFAULTS).unload();
		assertTrue(service.closed);
	}
}
