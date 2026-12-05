package org.jahia.community.jcrstats;

import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

/**
 * Runs JCR size computations asynchronously on a single background thread and caches the latest
 * result. A full subtree traversal can take a long time on large repositories, so the GraphQL API
 * exposes a fire-and-forget {@code compute} mutation plus {@code status}/{@code result} queries the
 * UI polls — instead of one synchronous call that would block the request until it times out.
 *
 * <p>Only one computation runs at a time; {@link #start(String)} is a no-op (returns {@code false})
 * while one is already in progress.</p>
 */
@Component(immediate = true, service = JcrStatsService.class)
public class JcrStatsService {

    private static final Logger LOGGER = LoggerFactory.getLogger(JcrStatsService.class);
    private static final String GENERIC_ERROR = "Computation failed. Check server logs for details.";

    private final AtomicBoolean running = new AtomicBoolean(false);
    // Cooperative cancellation flag: set by cancel(), polled by the running traversal between nodes.
    private final AtomicBoolean cancelRequested = new AtomicBoolean(false);
    private final AtomicLong visited = new AtomicLong();
    // S3077: NodeStats is a mutable object; an AtomicReference publishes it safely instead of a
    // bare volatile field (volatile only guarantees visibility of the reference, not the object).
    private final AtomicReference<NodeStats> lastResult = new AtomicReference<>();
    private volatile String lastPath;
    private volatile String lastError;
    private volatile long computedAt;
    private volatile long startedAt;
    private volatile long finishedAt;
    private volatile boolean lastRunCancelled;
    // S3077: a volatile reference to a mutable ExecutorService is not thread-safe. Creating the
    // single-threaded executor once at construction and holding it in a final field is the correct
    // publication — final fields are safely visible to every thread without volatile.
    private final ExecutorService executor = Executors.newSingleThreadExecutor(runnable -> {
        final Thread thread = new Thread(runnable, "jcr-stats-computation");
        thread.setDaemon(true);
        return thread;
    });

    @Activate
    public void activate() {
        executor.submit(() -> {
            try {
                JcrStatsComputer.restrictExistingStore();
            } catch (RepositoryException | RuntimeException e) {
                LOGGER.warn("Could not apply the access rules of the jcr-stats store: {}", e.toString());
            }
        });
    }

    @Deactivate
    public void deactivate() {
        executor.shutdownNow();
    }

    /**
     * Starts an asynchronous computation of the subtree at {@code path}. Returns {@code false}
     * without starting anything if a computation is already in progress.
     */
    public boolean start(String path) {
        final String effectivePath = (path == null || path.isEmpty()) ? "/" : path;
        if (!running.compareAndSet(false, true)) {
            return false;
        }
        lastError = null;
        lastRunCancelled = false;
        cancelRequested.set(false);
        visited.set(0L);
        startedAt = System.currentTimeMillis();
        finishedAt = 0L;
        // Configured exclusions (if the config service is available) are removed from the totals.
        // Shared with every other compute surface via JcrStatsComputer.liveExclusions() (D3 fix).
        final Predicate<String> excludedPath = JcrStatsComputer.liveExclusions();
        executor.submit(() -> {
            LOGGER.info("JCR stats computation started for path {}", effectivePath);
            final JcrStatsComputer computer = new JcrStatsComputer();
            try {
                final NodeStats tree = computer.computeStats(effectivePath, visited, cancelRequested::get, excludedPath);
                lastResult.set(tree);
                lastPath = effectivePath;
                computedAt = System.currentTimeMillis();
                // Auto-save the finished tree as a JSON snapshot so it can be reloaded later (history).
                computer.writeJsonSnapshot(tree, effectivePath);
            } catch (JcrStatsComputer.CancelledException e) {
                // Expected stop, not a failure: the traversal threw precisely because cancellation was
                // requested. Classifying by exception type (not by re-reading the flag) means a genuine
                // RepositoryException thrown after cancel is still reported as an error, not a clean stop.
                lastRunCancelled = true;
                LOGGER.info("JCR stats computation cancelled for path {} after {} nodes", effectivePath, visited.get());
            } catch (RepositoryException | RuntimeException e) {
                lastError = GENERIC_ERROR;
                LOGGER.error("Asynchronous JCR stats computation failed for path {}", effectivePath, e);
            } finally {
                finishedAt = System.currentTimeMillis();
                running.set(false);
                LOGGER.info("JCR stats computation finished for path {} in {} ms ({} nodes visited)",
                        effectivePath, finishedAt - startedAt, visited.get());
            }
        });
        return true;
    }

    public boolean isRunning() {
        return running.get();
    }

    /**
     * Requests cooperative cancellation of the in-progress computation. The running traversal polls
     * this flag between nodes and stops shortly after. Returns {@code true} if a computation was
     * running (so a cancellation was requested), {@code false} if there was nothing to cancel.
     */
    public boolean cancel() {
        if (!running.get()) {
            return false;
        }
        cancelRequested.set(true);
        LOGGER.info("JCR stats computation cancellation requested");
        return true;
    }

    /** Whether the last (or current) run ended because it was cancelled rather than completing/failing. */
    public boolean isLastRunCancelled() {
        return lastRunCancelled;
    }

    public NodeStats getLastResult() {
        return lastResult.get();
    }

    public String getLastPath() {
        return lastPath;
    }

    public String getLastError() {
        return lastError;
    }

    public long getComputedAt() {
        return computedAt;
    }

    /** Epoch millis when the current/last computation started (0 if none yet). */
    public long getStartedAt() {
        return startedAt;
    }

    /** Elapsed time in ms: live while running, otherwise the duration of the last run. */
    public long getElapsedMs() {
        if (startedAt == 0L) {
            return 0L;
        }
        final long end = running.get() ? System.currentTimeMillis() : finishedAt;
        return Math.max(0L, end - startedAt);
    }

    /** Number of nodes visited so far by the current/last computation. */
    public long getVisitedCount() {
        return visited.get();
    }
}
