package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

class KubectlCommandsTest {

	@Test
	void everyCommandNamesItsContextAndNamespaceInTheJoinedForm() {
		assertEquals(List.of("--context=dev", "--namespace=payments", "get", "deployments", "-o", "json"),
				KubectlCommands.list("dev", "payments", K8sKind.DEPLOYMENTS));
		assertEquals(List.of("--context=dev", "--namespace=payments", "delete", "pods", "web-1", "--wait=false"),
				KubectlCommands.delete("dev", "payments", K8sKind.PODS, "web-1"));
	}

	@Test
	void aContextNameThatLooksLikeAFlagStaysAValue() {
		List<String> args = KubectlCommands.namespaces("--kubeconfig=/tmp/evil");
		assertEquals("--context=--kubeconfig=/tmp/evil", args.getFirst());
		assertEquals(List.of("--context=arn:aws:eks:eu-west-1:1:cluster/x", "get", "namespaces", "-o", "json"),
				KubectlCommands.namespaces("arn:aws:eks:eu-west-1:1:cluster/x"));
	}

	@Test
	void namesKubernetesCouldNeverHaveIssuedAreRefused() {
		for (String name : List.of("-rf", "--all", "Web", "a b", "web;rm", "", "web/x")) {
			assertThrows(IllegalArgumentException.class,
					() -> KubectlCommands.delete("dev", "default", K8sKind.PODS, name), name);
		}
		assertThrows(IllegalArgumentException.class,
				() -> KubectlCommands.list("dev", "--all-namespaces", K8sKind.PODS));
		assertThrows(IllegalArgumentException.class, () -> KubectlCommands.namespaces("dev\n--x"));
	}

	@Test
	void scaleAndRestartOnlyApplyWhereKubectlAcceptsThem() {
		assertEquals(List.of("--context=dev", "--namespace=default", "scale", "deployments/web", "--replicas=3"),
				KubectlCommands.scale("dev", "default", K8sKind.DEPLOYMENTS, "web", 3));
		assertThrows(IllegalArgumentException.class,
				() -> KubectlCommands.scale("dev", "default", K8sKind.DAEMONSETS, "web", 3));
		assertThrows(IllegalArgumentException.class,
				() -> KubectlCommands.scale("dev", "default", K8sKind.DEPLOYMENTS, "web", -1));
		assertEquals(List.of("--context=dev", "--namespace=default", "rollout", "restart", "daemonsets/agent"),
				KubectlCommands.rolloutRestart("dev", "default", K8sKind.DAEMONSETS, "agent"));
		assertThrows(IllegalArgumentException.class,
				() -> KubectlCommands.rolloutRestart("dev", "default", K8sKind.PODS, "web"));
	}

	@Test
	void logsAskForTheContainerAndOptionallyThePreviousRun() {
		List<String> args = KubectlCommands.logs("dev", "default", "web-1", "app", true, 100);
		assertEquals(List.of("--context=dev", "--namespace=default", "logs", "web-1", "--container=app",
				"--tail=100", "--timestamps", "--previous"), args);
	}

	@Test
	void theShellScriptCarriesNoQuotes() {
		// pty4j joins arguments into one Windows command line, quoting only those with spaces.
		assertTrue(!KubectlCommands.SHELL_SCRIPT.contains("\"") && !KubectlCommands.SHELL_SCRIPT.contains("'"));
		List<String> exec = KubectlCommands.exec("dev", "default", "web-1", "app");
		assertEquals(List.of("--context=dev", "--namespace=default", "exec", "--stdin", "--tty", "web-1",
				"--container=app", "--", "sh", "-c", KubectlCommands.SHELL_SCRIPT), exec);
	}
}
