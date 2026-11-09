package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class K8sKindTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final Instant NOW = Instant.parse("2026-11-09T12:00:00Z");

	private static JsonNode json(String json) {
		return MAPPER.readTree(json.replace('`', '"'));
	}

	@Test
	void aPodRowCarriesKubectlsColumnsAndItsContainers() {
		JsonNode pod = json("{`metadata`:{`name`:`web-1`,`namespace`:`shop`,`creationTimestamp`:`2026-11-09T09:00:00Z`,"
				+ "`ownerReferences`:[{`kind`:`ConfigMap`},{`kind`:`ReplicaSet`,`controller`:true}]},"
				+ "`spec`:{`nodeName`:`node-a`,`containers`:[{`name`:`app`},{`name`:`proxy`}]},"
				+ "`status`:{`phase`:`Running`,`podIP`:`10.0.0.7`,`containerStatuses`:["
				+ "{`name`:`app`,`ready`:false,`restartCount`:3,`state`:{`waiting`:{`reason`:`CrashLoopBackOff`}}},"
				+ "{`name`:`proxy`,`ready`:true,`restartCount`:0,`state`:{`running`:{}}}]}}");

		KubeObject row = K8sKind.PODS.row(pod, NOW);

		assertEquals("web-1", row.name());
		assertEquals("shop", row.namespace());
		assertEquals("1/2", row.columns().get("Ready"));
		assertEquals("CrashLoopBackOff", row.columns().get("Status"));
		assertEquals("3", row.columns().get("Restarts"));
		assertEquals("3h", row.columns().get("Age"));
		assertEquals("node-a", row.columns().get("Node"));
		assertEquals(List.of("app", "proxy"), row.containers());
		// Only the container that restarted has a previous run to show.
		assertEquals(List.of("app"), row.restarted());
		assertTrue(row.controlled());
		assertEquals(KubeObject.Health.FAILING, row.health());
	}

	@Test
	void anOwnerThatIsNotAControllerPromisesNoReplacement() {
		assertFalse(K8sKind.controlled(json("{`metadata`:{`ownerReferences`:[{`kind`:`ConfigMap`}]}}")));
		assertFalse(K8sKind.controlled(json("{`metadata`:{`ownerReferences`:[{`kind`:`Foo`,`controller`:false}]}}")));
		assertFalse(K8sKind.controlled(json("{`metadata`:{}}")));
		assertTrue(K8sKind.controlled(json("{`metadata`:{`ownerReferences`:[{`kind`:`Job`,`controller`:true}]}}")));
	}

	@Test
	void aDeploymentBelowItsReplicaCountIsWaiting() {
		JsonNode deployment = json("{`metadata`:{`name`:`web`},`spec`:{`replicas`:3,`template`:{`spec`:"
				+ "{`containers`:[{`image`:`nginx:1.27`}]}}},`status`:{`readyReplicas`:1,`updatedReplicas`:3}}");
		KubeObject row = K8sKind.DEPLOYMENTS.row(deployment, NOW);
		assertEquals("1/3", row.columns().get("Ready"));
		assertEquals("0", row.columns().get("Available"));
		assertEquals("nginx:1.27", row.columns().get("Image"));
		assertEquals(KubeObject.Health.WAITING, row.health());
		assertFalse(row.controlled());
	}

	@Test
	void missingValuesShowAsADash() {
		KubeObject row = K8sKind.SERVICES.row(json("{`metadata`:{`name`:`api`},`spec`:{`type`:`ClusterIP`}}"), NOW);
		assertEquals("-", row.columns().get("Cluster IP"));
		assertEquals("<none>", row.columns().get("External IP"));
		assertEquals("-", row.columns().get("Age"));
	}

	@Test
	void serviceAndIngressAddressesAreJoined() {
		KubeObject service = K8sKind.SERVICES.row(json("{`metadata`:{`name`:`api`},`spec`:{`type`:`LoadBalancer`,"
				+ "`clusterIP`:`10.1.0.1`,`ports`:[{`port`:443,`nodePort`:30443,`protocol`:`TCP`}]},"
				+ "`status`:{`loadBalancer`:{`ingress`:[{`hostname`:`lb.example.com`}]}}}"), NOW);
		assertEquals("lb.example.com", service.columns().get("External IP"));
		assertEquals("443:30443/TCP", service.columns().get("Ports"));
	}

	@Test
	void onlyPodsConfigMapsAndSecretsOpenAsFolders() {
		for (K8sKind kind : K8sKind.values()) {
			assertEquals(kind == K8sKind.PODS || kind == K8sKind.CONFIGMAPS || kind == K8sKind.SECRETS, kind.folder(),
					kind.name());
		}
		assertFalse(K8sKind.namespacedKinds().contains(K8sKind.NAMESPACES));
		assertEquals("Name", K8sKind.JOBS.columns().getFirst());
	}

	@Test
	void agesReadLikeKubectl() {
		assertEquals("45s", Ages.format(Duration.ofSeconds(45)));
		assertEquals("12m", Ages.format(Duration.ofMinutes(12)));
		assertEquals("5h", Ages.format(Duration.ofHours(5)));
		assertEquals("3d", Ages.format(Duration.ofDays(3)));
		assertEquals("0s", Ages.format(Duration.ofSeconds(-5)));
		assertEquals("-", Ages.since("not a time", NOW));
	}
}
