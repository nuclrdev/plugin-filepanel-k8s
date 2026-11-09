package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class KubeErrorsTest {

	private static KubeException.Kind kind(String stderr) {
		return KubeErrors.classify(stderr, 1).kind();
	}

	@Test
	void sortsKubectlDiagnostics() {
		assertEquals(KubeException.Kind.FORBIDDEN, kind("Error from server (Forbidden): pods is forbidden: "
				+ "User \"jane\" cannot list resource \"pods\" in API group \"\" in the namespace \"kube-system\""));
		assertEquals(KubeException.Kind.NOT_FOUND, kind("Error from server (NotFound): pods \"web-1\" not found"));
		assertEquals(KubeException.Kind.CONFLICT, kind("Error from server (Conflict): Operation cannot be fulfilled "
				+ "on deployments.apps \"web\": the object has been modified"));
		assertEquals(KubeException.Kind.UNAUTHORIZED,
				kind("error: You must be logged in to the server (Unauthorized)"));
		assertEquals(KubeException.Kind.UNAUTHORIZED, kind("getting credentials: exec: executable aws failed"));
		assertEquals(KubeException.Kind.UNREACHABLE, kind("Unable to connect to the server: dial tcp "
				+ "10.0.0.1:6443: i/o timeout"));
		// What kubectl on Windows prints for a GKE cluster that does not answer.
		assertEquals(KubeException.Kind.UNREACHABLE, kind("E1109 memcache.go:265] \"Unhandled Error\" err=\"couldn't get "
				+ "current server API group list: Get \\\"https://34.134.221.126/api?timeout=32s\\\": dial tcp "
				+ "34.134.221.126:443: connectex: A connection attempt failed\""));
		assertEquals(KubeException.Kind.COMMAND_FAILED, kind("error: unknown flag: --frobnicate"));
	}

	@Test
	void aForbiddenErrorThatNamesAUserIsStillForbidden() {
		// "User ... cannot" must not be mistaken for a login problem.
		assertEquals(KubeException.Kind.FORBIDDEN, kind("Error from server (Forbidden): secrets is forbidden: "
				+ "User \"system:serviceaccount:ci:unauthorized-bot\" cannot get resource \"secrets\""));
	}

	@Test
	void keepsTheMessageWithoutKubectlsPrefixAndExplainsSilence() {
		assertEquals("unknown command", KubeErrors.classify("error: unknown command", 1).getMessage());
		assertEquals("kubectl exited with code 7.", KubeErrors.classify("", 7).getMessage());
	}
}
