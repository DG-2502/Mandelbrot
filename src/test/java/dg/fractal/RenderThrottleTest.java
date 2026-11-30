package dg.fractal;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertTrue;

class RenderThrottleTest {
    @Test
    void continuousRequestsDoNotStarveScheduledRender() throws InterruptedException {
        CountDownLatch renderStarted = new CountDownLatch(1);
        AtomicBoolean keepRequesting = new AtomicBoolean(true);
        RenderThrottle throttle = new RenderThrottle(renderStarted::countDown, 30);
        Thread requester = new Thread(() -> {
            while (keepRequesting.get()) {
                throttle.request();
                try {
                    Thread.sleep(5);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        requester.setDaemon(true);

        try {
            requester.start();
            assertTrue(renderStarted.await(500, TimeUnit.MILLISECONDS));
        } finally {
            keepRequesting.set(false);
            requester.interrupt();
            requester.join();
            throttle.close();
        }
    }
}