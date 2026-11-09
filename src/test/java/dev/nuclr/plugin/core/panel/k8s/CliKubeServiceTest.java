package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.ObjectMapper;

class CliKubeServiceTest {

	@Test
	void contextsAreReadWithoutTouchingCredentials() {
		String config = """
				{"current-context":"prod","contexts":[
				  {"name":"dev","context":{"cluster":"kind-dev","user":"kind-dev"}},
				  {"name":"prod","context":{"cluster":"eks","user":"sso","namespace":"payments"}}],
				 "users":[{"name":"sso","user":{"token":"REDACTED"}}]}""";
		List<KubeContext> contexts = CliKubeService.parseContexts(new ObjectMapper().readTree(config));

		assertEquals(2, contexts.size());
		assertEquals("dev", contexts.get(0).name());
		assertEquals("default", contexts.get(0).defaultNamespace());
		assertFalse(contexts.get(0).current());
		assertEquals("payments", contexts.get(1).defaultNamespace());
		assertTrue(contexts.get(1).current());
	}

	@Test
	void aListBecomesRowsOfItsKind() throws KubeException {
		try (var service = new CliKubeService(Clock.fixed(Instant.parse("2026-11-09T12:00:00Z"), ZoneOffset.UTC))) {
			List<KubeObject> rows = service.rows(K8sKind.NAMESPACES, """
					{"items":[{"metadata":{"name":"default","creationTimestamp":"2026-11-08T12:00:00Z"},
					           "status":{"phase":"Active"}},
					          {"metadata":{"name":"old"},"status":{"phase":"Terminating"}}]}""");
			assertEquals(2, rows.size());
			assertEquals("24h", rows.get(0).columns().get("Age"));
			assertEquals(KubeObject.Health.WAITING, rows.get(1).health());
		}
	}

	@Test
	void emptyOutputIsAnEmptyList() throws KubeException {
		try (var service = new CliKubeService()) {
			assertEquals(List.of(), service.rows(K8sKind.PODS, ""));
		}
	}
}
