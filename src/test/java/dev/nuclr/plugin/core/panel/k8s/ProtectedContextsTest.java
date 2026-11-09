package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ProtectedContextsTest {

	@Test
	void theDefaultsProtectProductionLookingNames() {
		var contexts = new ProtectedContexts(ProtectedContexts.DEFAULT_PROTECTED, "");
		assertTrue(contexts.isProtected("prod-eu"));
		assertTrue(contexts.isProtected("arn:aws:eks:eu-west-1:1:cluster/PRD-payments"));
		assertTrue(contexts.isProtected("shop-live"));
		assertFalse(contexts.isProtected("kind-dev"));
		assertFalse(contexts.isReadOnly("prod-eu"));
	}

	@Test
	void globsAreLiteralApartFromTheirWildcards() {
		var contexts = new ProtectedContexts("gke_*_europe-west?_main", "");
		assertTrue(contexts.isProtected("gke_shop_europe-west1_main"));
		assertFalse(contexts.isProtected("gke_shop_europe-west12_main"));
		// A dot in a glob is a dot, not "any character".
		assertFalse(new ProtectedContexts("a.b", "").isProtected("axb"));
	}

	@Test
	void aReadOnlyContextIsProtectedToo() {
		var contexts = new ProtectedContexts("", "audit-*");
		assertTrue(contexts.isReadOnly("audit-eu"));
		assertTrue(contexts.isProtected("audit-eu"));
		assertFalse(contexts.isProtected(null));
	}

	@Test
	void actionsFollowTheKindAndTheContext() {
		assertEquals(new K8sActions(true, true, true, false, true), K8sActions.forKind(K8sKind.PODS, false, true));
		assertEquals(new K8sActions(true, true, true, false, false), K8sActions.forKind(K8sKind.PODS, false, false));
		assertEquals(new K8sActions(true, false, true, true, true), K8sActions.forKind(K8sKind.DEPLOYMENTS, false, true));
		assertEquals(new K8sActions(true, false, false, false, false),
				K8sActions.forKind(K8sKind.DEPLOYMENTS, true, true));
		assertEquals(new K8sActions(true, false, false, false, false), K8sActions.forKind(K8sKind.NAMESPACES, false, false));
		assertEquals(K8sActions.NONE, K8sActions.forKind(null, false, false));
	}
}
