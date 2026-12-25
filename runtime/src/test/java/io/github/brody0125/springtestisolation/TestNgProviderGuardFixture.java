package io.github.brody0125.springtestisolation;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.testng.annotations.*;
import static org.testng.Assert.*;

/** Executed only by the native TestNG guard task, which must report one failure. */
public class TestNgProviderGuardFixture {
    private final CountDownLatch overlap = new CountDownLatch(2);
    private final AtomicInteger active = new AtomicInteger(), peak = new AtomicInteger(), rows = new AtomicInteger();
    private final AtomicInteger sequential = new AtomicInteger();

    @Test(priority = -2) public void sentinel() {
        System.out.println("PROVIDER_GUARD sentinel");
    }

    @DataProvider public Object[][] sequentialInputs() { return new Object[][]{{0}, {1}, {2}}; }

    @Test(priority = -1, dataProvider = "sequentialInputs") public void sequentialRow(int row) {
        assertEquals(sequential.getAndUpdate(mask -> mask | (1 << row)) & (1 << row), 0);
        System.out.println("PROVIDER_GUARD sequential=" + row);
    }

    @DataProvider(parallel = true) public Object[][] parallelInputs() {
        System.out.println("PROVIDER_GUARD parallel-provider");
        return new Object[][]{{0}, {1}};
    }

    @Test(dataProvider = "parallelInputs") public void parallelRow(int row) throws InterruptedException {
        System.out.println("PROVIDER_GUARD parallel-body=" + row);
        peak.accumulateAndGet(active.incrementAndGet(), Math::max);
        rows.incrementAndGet();
        overlap.countDown();
        try { assertTrue(overlap.await(5, TimeUnit.SECONDS), "parallel rows did not overlap"); }
        finally { active.decrementAndGet(); }
    }

    @AfterClass(alwaysRun = true) public void report() {
        System.out.println("PROVIDER_GUARD rows=" + rows.get() + " peak=" + peak.get());
        System.out.println("PROVIDER_GUARD sequential-mask=" + sequential.get());
    }
}
