package com.apiintel.repository;

import java.awt.GraphicsEnvironment;
import java.io.File;
import java.security.Principal;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JFileChooser;
import javax.swing.SwingUtilities;
import javax.swing.UIManager;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

/**
 * Desktop folder picker for local single-machine installations. A headless remote pod cannot
 * represent a workstation path and reports the picker as unavailable instead of pretending otherwise.
 */
@Service
public class LocalFolderPickerService {
  private final AtomicBoolean open = new AtomicBoolean();

  public String pickFolder(Principal principal) {
    if (!open.compareAndSet(false, true)) {
      throw new ResponseStatusException(HttpStatus.CONFLICT, "A folder picker is already open on the application host");
    }
    try {
      if (GraphicsEnvironment.isHeadless()) {
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST,
            "The native folder picker is unavailable on this headless application host. Use a mounted server path or a local workstation agent.");
      }
      var task = new java.util.concurrent.FutureTask<>(() -> {
        final File[] chosen = new File[1];
        SwingUtilities.invokeAndWait(() -> {
          try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
          } catch (Exception ignored) {
            // The default look and feel still provides a valid desktop picker.
          }
          var chooser = new JFileChooser();
          chooser.setDialogTitle("Choose a Git checkout or parent folder");
          chooser.setFileSelectionMode(JFileChooser.DIRECTORIES_ONLY);
          chooser.setMultiSelectionEnabled(false);
          chooser.setApproveButtonText("Use this folder");
          File home = new File(System.getProperty("user.home", "."));
          if (home.isDirectory()) chooser.setCurrentDirectory(home);
          if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chosen[0] = chooser.getSelectedFile();
        });
        return chosen[0] == null ? null : chosen[0].getCanonicalPath();
      });
      var thread = new Thread(task, "local-folder-picker");
      thread.setDaemon(true);
      thread.start();
      String selected = task.get(2, TimeUnit.MINUTES);
      if (selected == null) throw new ResponseStatusException(HttpStatus.CONFLICT, "No folder was selected");
      return selected;
    } catch (java.util.concurrent.TimeoutException failure) {
      throw new ResponseStatusException(HttpStatus.REQUEST_TIMEOUT, "The folder picker timed out");
    } catch (InterruptedException failure) {
      Thread.currentThread().interrupt();
      throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "The folder picker was interrupted");
    } catch (java.util.concurrent.ExecutionException failure) {
      throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The native folder picker is unavailable on this application host");
    } finally {
      open.set(false);
    }
  }
}
