package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

class K8sResourceTest {

	private static final String EKS = "arn:aws:eks:eu-west-1:123:cluster/shop";

	@Test
	void contextNamesWithSlashesStayOneSegment() {
		K8sResource context = K8sResource.context(EKS, "default");
		assertEquals("k8s://arn%3Aaws%3Aeks%3Aeu-west-1%3A123%3Acluster%2Fshop/", context.getUuid());
		assertEquals(EKS, K8sResource.context(context));
		assertEquals(EKS, context.getName());
	}

	@Test
	void eachFolderLeadsBackToItsParent() {
		K8sResource pod = K8sResource.object(EKS, "default", FakeKubeService.object(K8sKind.PODS, "shop", "web-1"));
		assertTrue(pod.isFolder());

		K8sResource kind = K8sResource.parentOf(pod);
		assertEquals(K8sResource.KIND_KIND, K8sResource.kind(kind));
		assertEquals(K8sKind.PODS, K8sResource.objectKind(kind));

		K8sResource namespace = K8sResource.parentOf(kind);
		assertEquals("shop", K8sResource.namespace(namespace));
		K8sResource context = K8sResource.parentOf(namespace);
		assertEquals(EKS, K8sResource.context(context));
		assertEquals(K8sResource.KIND_ROOT, K8sResource.kind(K8sResource.parentOf(context)));
		assertNull(K8sResource.parentOf(K8sResource.root()));

		K8sResource logs = K8sResource.podLogs(pod);
		assertEquals(pod.getUuid(), K8sResource.parentOf(logs).getUuid());
	}

	@Test
	void anObjectRemembersWhatItsCommandsNeed() {
		K8sResource pod = K8sResource.object("dev", "default", FakeKubeService.object(K8sKind.PODS, "shop", "web-1"));
		assertEquals(List.of("app", "sidecar"), K8sResource.containers(pod));
		assertEquals(List.of("app"), K8sResource.restarted(pod));
		assertTrue(K8sResource.controlled(pod));
		assertEquals("Running", pod.getMetadata("Status", ""));

		K8sResource deployment = K8sResource.object("dev", "default",
				FakeKubeService.object(K8sKind.DEPLOYMENTS, "shop", "web"));
		assertFalse(deployment.isFolder());
	}

	@Test
	void aDocumentIsFetchedOnlyWhenOpened() throws Exception {
		K8sResource pod = K8sResource.object("dev", "default", FakeKubeService.object(K8sKind.PODS, "shop", "web-1"));
		int[] fetches = { 0 };
		K8sResource document = K8sResource.document(pod, K8sResource.Document.DESCRIBE, null, "describe.txt", "",
				(doc, cancelled) -> {
					fetches[0]++;
					return "described " + K8sResource.objectName(doc);
				});
		assertEquals(0, fetches[0]);
		assertEquals(pod.getUuid() + "describe.txt", document.getUuid());
		try (InputStream in = document.openInputStream()) {
			assertEquals("described web-1", new String(in.readAllBytes(), StandardCharsets.UTF_8));
		}
		assertEquals(1, fetches[0]);
	}

	@Test
	void aFailedFetchSurfacesAsTheUserMessage() {
		K8sResource pod = K8sResource.object("dev", "default", FakeKubeService.object(K8sKind.PODS, "shop", "web-1"));
		K8sResource document = K8sResource.document(pod, K8sResource.Document.YAML, null, "web-1.yaml", "",
				(doc, cancelled) -> {
					throw new KubeException(KubeException.Kind.FORBIDDEN, "nope");
				});
		IOException failure = assertThrows(IOException.class, document::openInputStream);
		assertTrue(failure.getMessage().contains("not allowed"));
	}
}
