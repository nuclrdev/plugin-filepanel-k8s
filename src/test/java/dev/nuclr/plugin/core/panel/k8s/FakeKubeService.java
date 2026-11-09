package dev.nuclr.plugin.core.panel.k8s;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

/** Records every write and answers reads from canned data; no cluster, no kubectl. */
final class FakeKubeService implements KubeService {

	final List<String> calls = Collections.synchronizedList(new ArrayList<>());
	final Set<String> refused;
	boolean namespacesForbidden;
	boolean closed;
	int invalidations;

	FakeKubeService(Set<String> refused) {
		this.refused = refused;
	}

	@Override
	public List<KubeContext> contexts(BooleanSupplier cancelled) {
		return List.of(new KubeContext("dev", "dev-cluster", "me", "", true),
				new KubeContext("prod-eu", "prod", "me", "payments", false));
	}

	@Override
	public List<KubeObject> namespaces(String context, BooleanSupplier cancelled) throws KubeException {
		if (namespacesForbidden) {
			throw new KubeException(KubeException.Kind.FORBIDDEN, "namespaces is forbidden");
		}
		return List.of(object(K8sKind.NAMESPACES, "", "default"), object(K8sKind.NAMESPACES, "", "payments"));
	}

	@Override
	public List<KubeObject> list(String context, String namespace, K8sKind kind, BooleanSupplier cancelled) {
		return List.of(object(kind, namespace, "web"), object(kind, namespace, "worker"));
	}

	static KubeObject object(K8sKind kind, String namespace, String name) {
		boolean pod = kind == K8sKind.PODS;
		return new KubeObject(kind, namespace, name, Map.of("Status", "Running"), KubeObject.Health.HEALTHY,
				pod ? List.of("app", "sidecar") : List.of(), pod ? List.of("app") : List.of(), true);
	}

	@Override
	public String yaml(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled) {
		return "kind: " + kind.resource() + "\nname: " + name;
	}

	@Override
	public String describe(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled) {
		return "Name: " + name;
	}

	@Override
	public String podEvents(String context, String namespace, String pod, BooleanSupplier cancelled) {
		return "events of " + pod;
	}

	@Override
	public String logs(String context, String namespace, String pod, String container, boolean previous,
			BooleanSupplier cancelled) {
		return (previous ? "previous " : "") + "log of " + pod + "/" + container;
	}

	@Override
	public List<String> dataKeys(String context, String namespace, K8sKind kind, String name,
			BooleanSupplier cancelled) {
		return List.of("password", "user");
	}

	@Override
	public String dataValue(String context, String namespace, K8sKind kind, String name, String key,
			BooleanSupplier cancelled) {
		return "value of " + key;
	}

	@Override
	public void delete(String context, String namespace, K8sKind kind, String name, BooleanSupplier cancelled)
			throws KubeException {
		record("delete", context, kind, name);
	}

	@Override
	public void scale(String context, String namespace, K8sKind kind, String name, int replicas,
			BooleanSupplier cancelled) throws KubeException {
		record("scale=" + replicas, context, kind, name);
	}

	@Override
	public void rolloutRestart(String context, String namespace, K8sKind kind, String name,
			BooleanSupplier cancelled) throws KubeException {
		record("restart", context, kind, name);
	}

	private void record(String verb, String context, K8sKind kind, String name) throws KubeException {
		calls.add(verb + ":" + context + ":" + kind.resource() + "/" + name);
		if (refused.contains(name)) {
			throw new KubeException(KubeException.Kind.FORBIDDEN, name + " is forbidden");
		}
	}

	@Override
	public List<String> shellCommand(String context, String namespace, String pod, String container) {
		return List.of("kubectl", "exec", pod);
	}

	@Override
	public void invalidate() {
		invalidations++;
	}

	@Override
	public void close() {
		closed = true;
	}
}
