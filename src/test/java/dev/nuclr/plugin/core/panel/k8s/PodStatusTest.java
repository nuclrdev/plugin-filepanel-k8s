package dev.nuclr.plugin.core.panel.k8s;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class PodStatusTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	private static JsonNode pod(String json) {
		return MAPPER.readTree(json.replace('`', '"'));
	}

	@Test
	void aRunningPodIsRunning() {
		JsonNode pod = pod("{`status`:{`phase`:`Running`,`containerStatuses`:[{`ready`:true,`state`:{`running`:{}}}]}}");
		assertEquals("Running", PodStatus.of(pod));
		assertEquals(KubeObject.Health.HEALTHY, PodStatus.health("Running"));
	}

	@Test
	void aWaitingReasonWinsOverThePhase() {
		JsonNode pod = pod("{`status`:{`phase`:`Running`,`containerStatuses`:[{`ready`:false,"
				+ "`state`:{`waiting`:{`reason`:`CrashLoopBackOff`}}}]}}");
		assertEquals("CrashLoopBackOff", PodStatus.of(pod));
		assertEquals(KubeObject.Health.FAILING, PodStatus.health("CrashLoopBackOff"));
	}

	@Test
	void aTerminatedContainerShowsItsReasonOrExitCode() {
		assertEquals("OOMKilled", PodStatus.of(pod("{`status`:{`phase`:`Running`,`containerStatuses`:"
				+ "[{`state`:{`terminated`:{`reason`:`OOMKilled`,`exitCode`:137}}}]}}")));
		assertEquals("ExitCode:3", PodStatus.of(pod("{`status`:{`phase`:`Failed`,`containerStatuses`:"
				+ "[{`state`:{`terminated`:{`exitCode`:3}}}]}}")));
	}

	@Test
	void unfinishedInitContainersAreCounted() {
		JsonNode pod = pod("{`spec`:{`initContainers`:[{},{}]},`status`:{`phase`:`Pending`,`initContainerStatuses`:"
				+ "[{`state`:{`terminated`:{`exitCode`:0}}},{`state`:{`running`:{}}}]}}");
		assertEquals("Init:1/2", PodStatus.of(pod));
		assertEquals(KubeObject.Health.WAITING, PodStatus.health("Init:1/2"));
		assertEquals("Init:ImagePullBackOff", PodStatus.of(pod("{`status`:{`initContainerStatuses`:"
				+ "[{`state`:{`waiting`:{`reason`:`ImagePullBackOff`}}}]}}")));
		assertEquals(KubeObject.Health.FAILING, PodStatus.health("Init:ImagePullBackOff"));
	}

	@Test
	void aPodBeingDeletedIsTerminating() {
		JsonNode pod = pod("{`metadata`:{`deletionTimestamp`:`2026-11-09T10:00:00Z`},"
				+ "`status`:{`phase`:`Running`,`containerStatuses`:[{`ready`:true,`state`:{`running`:{}}}]}}");
		assertEquals("Terminating", PodStatus.of(pod));
		assertEquals(KubeObject.Health.WAITING, PodStatus.health("Terminating"));
	}

	@Test
	void anEvictedPodShowsTheEviction() {
		assertEquals("Evicted", PodStatus.of(pod("{`status`:{`phase`:`Failed`,`reason`:`Evicted`}}")));
		assertEquals(KubeObject.Health.FAILING, PodStatus.health("Evicted"));
	}
}
