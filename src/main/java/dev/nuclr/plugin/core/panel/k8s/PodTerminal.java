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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.List;
import java.util.concurrent.TimeUnit;

import com.pty4j.PtyProcess;
import com.pty4j.PtyProcessBuilder;
import com.pty4j.WinSize;

import dev.nuclr.platform.plugin.NuclrTerminalSession;
import lombok.extern.slf4j.Slf4j;

/**
 * A shell in a pod's container, shown in Commander's console (Ctrl+O).
 *
 * <p>{@code kubectl exec --tty} refuses to start unless its own stdin is a terminal, so it runs in
 * a pseudo-terminal from pty4j, which Commander ships. Resizing the console resizes that terminal,
 * and kubectl passes the new size on to the container.
 */
@Slf4j
final class PodTerminal implements NuclrTerminalSession {

	private final PtyProcess process;
	private final String name;

	private PodTerminal(PtyProcess process, String name) {
		this.process = process;
		this.name = name;
	}

	static PodTerminal start(List<String> command, String name, int columns, int rows) throws IOException {
		var environment = new HashMap<>(System.getenv());
		environment.putIfAbsent("TERM", "xterm-256color");
		PtyProcess process = new PtyProcessBuilder()
				.setCommand(command.toArray(String[]::new))
				.setEnvironment(environment)
				.setInitialColumns(columns)
				.setInitialRows(rows)
				.setRedirectErrorStream(true)
				.start();
		log.info("Opened pod shell {}", name);
		return new PodTerminal(process, name);
	}

	@Override
	public InputStream output() {
		return process.getInputStream();
	}

	@Override
	public OutputStream input() {
		return process.getOutputStream();
	}

	@Override
	public boolean isAlive() {
		return process.isAlive();
	}

	@Override
	public int waitFor() throws InterruptedException {
		return process.waitFor();
	}

	@Override
	public void resize(int columns, int rows) {
		try {
			process.setWinSize(new WinSize(columns, rows));
		} catch (RuntimeException e) {
			log.debug("Could not resize pod shell {}: {}", name, e.getMessage());
		}
	}

	@Override
	public String name() {
		return name;
	}

	@Override
	public void close() {
		if (!process.isAlive()) {
			return;
		}
		process.destroy();
		try {
			if (!process.waitFor(1, TimeUnit.SECONDS)) {
				process.destroyForcibly();
			}
		} catch (InterruptedException e) {
			process.destroyForcibly();
			Thread.currentThread().interrupt();
		}
	}
}
