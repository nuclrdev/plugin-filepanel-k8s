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

import static dev.nuclr.plugin.core.panel.k8s.Messages.tr;

import java.awt.KeyboardFocusManager;
import java.awt.Window;

import javax.swing.JDialog;
import javax.swing.JOptionPane;
import javax.swing.SwingUtilities;

import lombok.extern.slf4j.Slf4j;

/**
 * The panel's modal messages. All of them are option panes, which close with Esc; destructive ones
 * put the focus on Cancel.
 */
@Slf4j
final class K8sDialogs {

	private K8sDialogs() {
	}

	static void error(String title, String message) {
		SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(activeWindow(), message,
				title, JOptionPane.ERROR_MESSAGE));
	}

	static void error(String title, KubeException error) {
		if (error != null && error.kind() != KubeException.Kind.CANCELLED) {
			error(title, error.userMessage());
		}
	}

	static void info(String title, String message) {
		SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(activeWindow(), message,
				title, JOptionPane.INFORMATION_MESSAGE));
	}

	/** Ask before an action that cannot be undone; Cancel is the default button. */
	static boolean confirmDestructive(String title, String message, String action) {
		Object[] options = { action, tr("dialog.cancel") };
		var result = new boolean[1];
		onEdtAndWait(() -> {
			var pane = new JOptionPane(message, JOptionPane.WARNING_MESSAGE,
					JOptionPane.DEFAULT_OPTION, null, options, options[1]);
			JDialog dialog = pane.createDialog(activeWindow(), title);
			dialog.setVisible(true);
			dialog.dispose();
			result[0] = options[0].equals(pane.getValue());
		});
		return result[0];
	}

	/**
	 * Ask for {@code expected} to be typed before a write to a protected context.
	 *
	 * @return whether the user typed it exactly
	 */
	static boolean confirmTyped(String title, String message, String expected) {
		String typed = prompt(title, message + System.lineSeparator() + System.lineSeparator()
				+ tr("protected.type", expected));
		if (typed == null) {
			return false;
		}
		if (!typed.strip().equals(expected)) {
			error(title, tr("protected.mismatch", expected));
			return false;
		}
		return true;
	}

	static String prompt(String title, String message) {
		return prompt(title, message, null);
	}

	static String prompt(String title, String message, String initial) {
		var result = new String[1];
		onEdtAndWait(() -> {
			Object value = JOptionPane.showInputDialog(activeWindow(), message, title,
					JOptionPane.PLAIN_MESSAGE, null, null, initial);
			result[0] = value == null ? null : value.toString();
		});
		return result[0];
	}

	static Window activeWindow() {
		return KeyboardFocusManager.getCurrentKeyboardFocusManager().getActiveWindow();
	}

	static void onEdtAndWait(Runnable runnable) {
		if (SwingUtilities.isEventDispatchThread()) {
			runnable.run();
			return;
		}
		try {
			SwingUtilities.invokeAndWait(runnable);
		} catch (Exception e) {
			log.warn("Could not run Kubernetes dialog on the EDT: {}", e.getMessage(), e);
		}
	}
}
