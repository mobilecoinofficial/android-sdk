// Copyright (c) 2020-2026 MobileCoin. All rights reserved.

package com.mobilecoin.lib;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doCallRealMethod;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import com.mobilecoin.lib.exceptions.FogSyncException;
import com.mobilecoin.lib.exceptions.NetworkException;
import com.mobilecoin.lib.network.NetworkResult;

import fog_ledger.Ledger;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;

import java.lang.reflect.Field;
import java.util.Collections;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

@RunWith(RobolectricTestRunner.class)
public class TxOutStoreSyncedFlagTest {

    private TxOutStore store;
    private AttestedViewClient viewClient;
    private AttestedLedgerClient ledgerClient;
    private FogBlockClient blockClient;
    private final CountDownLatch[] refreshStarted = {new CountDownLatch(1), new CountDownLatch(1)};
    private final CountDownLatch[] refreshMayFinish = {new CountDownLatch(1), new CountDownLatch(1)};
    private final Throwable[] refreshFailures = new Throwable[2];
    private final ExecutorService executor = Executors.newFixedThreadPool(2);

    @Before
    public void setUp() throws Exception {
        store = spy(new TxOutStore(null));
        doReturn(Collections.emptySet()).when(store)
                .updateRNGsAndTxOuts(any(), any(), any(), any());
        doNothing().when(store).updateKeyImages(any());
        viewClient = mock(AttestedViewClient.class);
        ledgerClient = mock(AttestedLedgerClient.class);
        blockClient = mock(FogBlockClient.class);
    }

    @After
    public void tearDown() {
        executor.shutdownNow();
    }

    private void blockKeyImageUpdates() throws Exception {
        AtomicInteger keyImageUpdates = new AtomicInteger();
        doAnswer(invocation -> {
            int update = keyImageUpdates.getAndIncrement();
            if (update >= refreshStarted.length) {
                return null;
            }
            refreshStarted[update].countDown();
            assertTrue(refreshMayFinish[update].await(10, TimeUnit.SECONDS));
            if (refreshFailures[update] != null) {
                throw refreshFailures[update];
            }
            return null;
        }).when(store).updateKeyImages(any());
    }

    private Future<Void> startRefresh() {
        return executor.submit((Callable<Void>) () -> {
            store.refresh(viewClient, ledgerClient, blockClient);
            return null;
        });
    }

    private void setViewBlockIndex(UnsignedLong index) throws Exception {
        Field field = TxOutStore.class.getDeclaredField("viewBlockIndex");
        field.setAccessible(true);
        field.set(store, index);
    }

    private void setConsensusBlockIndex(UnsignedLong index) throws Exception {
        Field field = TxOutStore.class.getDeclaredField("consensusBlockIndex");
        field.setAccessible(true);
        field.set(store, index);
    }

    private NetworkException newNetworkException() {
        return new NetworkException(new NetworkResult(NetworkResult.ResultCode.UNAVAILABLE));
    }

    @Test
    public void wasLastRefreshComplete_isFalseForANewStore() {
        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isTrueAfterARefreshCompletes() throws Exception {
        store.refresh(viewClient, ledgerClient, blockClient);

        assertTrue(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenARefreshThrowsFogSyncException() throws Exception {
        setViewBlockIndex(UnsignedLong.fromLongBits(100));

        assertThrows(FogSyncException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenARefreshAfterASyncedOneThrows() throws Exception {
        store.refresh(viewClient, ledgerClient, blockClient);
        setViewBlockIndex(UnsignedLong.fromLongBits(100));

        assertThrows(FogSyncException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenConsensusIsAheadOfTheStore() throws Exception {
        setConsensusBlockIndex(UnsignedLong.fromLongBits(100));

        assertThrows(FogSyncException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenARefreshThrowsNetworkException()
            throws Exception {
        doThrow(newNetworkException()).when(store).updateKeyImages(any());

        assertThrows(NetworkException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseForARestoredStoreThatWasComplete() throws Exception {
        store.refresh(viewClient, ledgerClient, blockClient);
        assertTrue(store.wasLastRefreshComplete());

        TxOutStore restored = TxOutStore.fromBytes(store.toByteArray());

        assertFalse(restored.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isTrueAfterTwoSequentialRefreshes() throws Exception {
        store.refresh(viewClient, ledgerClient, blockClient);
        store.refresh(viewClient, ledgerClient, blockClient);

        assertTrue(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenARefreshThrowsRuntimeException()
            throws Exception {
        doThrow(new IllegalStateException()).when(store).updateKeyImages(any());

        assertThrows(IllegalStateException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenALaterOverlappingRefreshThrows()
            throws Exception {
        refreshFailures[1] = newNetworkException();
        blockKeyImageUpdates();
        Future<Void> olderRefresh = startRefresh();
        assertTrue(refreshStarted[0].await(10, TimeUnit.SECONDS));
        Future<Void> newerRefresh = startRefresh();
        assertTrue(refreshStarted[1].await(10, TimeUnit.SECONDS));

        refreshMayFinish[1].countDown();
        assertThrows(ExecutionException.class, () -> newerRefresh.get(10, TimeUnit.SECONDS));
        refreshMayFinish[0].countDown();
        olderRefresh.get(10, TimeUnit.SECONDS);

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenAnOlderRefreshCompletesAfterANewerOne()
            throws Exception {
        blockKeyImageUpdates();
        Future<Void> olderRefresh = startRefresh();
        assertTrue(refreshStarted[0].await(10, TimeUnit.SECONDS));
        Future<Void> newerRefresh = startRefresh();
        assertTrue(refreshStarted[1].await(10, TimeUnit.SECONDS));

        refreshMayFinish[1].countDown();
        newerRefresh.get(10, TimeUnit.SECONDS);
        refreshMayFinish[0].countDown();
        olderRefresh.get(10, TimeUnit.SECONDS);

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenANewerRefreshCompletesAfterAnOlderOne()
            throws Exception {
        blockKeyImageUpdates();
        Future<Void> olderRefresh = startRefresh();
        assertTrue(refreshStarted[0].await(10, TimeUnit.SECONDS));
        Future<Void> newerRefresh = startRefresh();
        assertTrue(refreshStarted[1].await(10, TimeUnit.SECONDS));

        refreshMayFinish[0].countDown();
        olderRefresh.get(10, TimeUnit.SECONDS);
        refreshMayFinish[1].countDown();
        newerRefresh.get(10, TimeUnit.SECONDS);

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenAnOlderRefreshThrowsAfterANewerOneCompletes()
            throws Exception {
        refreshFailures[0] = newNetworkException();
        blockKeyImageUpdates();
        Future<Void> olderRefresh = startRefresh();
        assertTrue(refreshStarted[0].await(10, TimeUnit.SECONDS));
        Future<Void> newerRefresh = startRefresh();
        assertTrue(refreshStarted[1].await(10, TimeUnit.SECONDS));

        refreshMayFinish[1].countDown();
        newerRefresh.get(10, TimeUnit.SECONDS);
        refreshMayFinish[0].countDown();
        assertThrows(ExecutionException.class, () -> olderRefresh.get(10, TimeUnit.SECONDS));

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isTrueWhenARefreshRunsAloneAfterAnOverlap()
            throws Exception {
        blockKeyImageUpdates();
        Future<Void> olderRefresh = startRefresh();
        assertTrue(refreshStarted[0].await(10, TimeUnit.SECONDS));
        Future<Void> newerRefresh = startRefresh();
        assertTrue(refreshStarted[1].await(10, TimeUnit.SECONDS));
        refreshMayFinish[0].countDown();
        refreshMayFinish[1].countDown();
        olderRefresh.get(10, TimeUnit.SECONDS);
        newerRefresh.get(10, TimeUnit.SECONDS);

        store.refresh(viewClient, ledgerClient, blockClient);

        assertTrue(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isTrueWhenARefreshRunsAloneAfterAThrownRefresh()
            throws Exception {
        doThrow(newNetworkException()).when(store).updateKeyImages(any());
        assertThrows(NetworkException.class,
                () -> store.refresh(viewClient, ledgerClient, blockClient));
        doNothing().when(store).updateKeyImages(any());

        store.refresh(viewClient, ledgerClient, blockClient);

        assertTrue(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenAThirdRefreshFinishesWhileTheSecondStillRuns()
            throws Exception {
        CountDownLatch[] started = {
                new CountDownLatch(1), new CountDownLatch(1), new CountDownLatch(1)};
        CountDownLatch[] mayFinish = {
                new CountDownLatch(1), new CountDownLatch(1), new CountDownLatch(1)};
        AtomicInteger keyImageUpdates = new AtomicInteger();
        doAnswer(invocation -> {
            int update = keyImageUpdates.getAndIncrement();
            started[update].countDown();
            assertTrue(mayFinish[update].await(10, TimeUnit.SECONDS));
            return null;
        }).when(store).updateKeyImages(any());
        Future<Void> firstRefresh = startRefresh();
        assertTrue(started[0].await(10, TimeUnit.SECONDS));
        Future<Void> secondRefresh = startRefresh();
        assertTrue(started[1].await(10, TimeUnit.SECONDS));
        mayFinish[0].countDown();
        firstRefresh.get(10, TimeUnit.SECONDS);
        Future<Void> thirdRefresh = startRefresh();
        assertTrue(started[2].await(10, TimeUnit.SECONDS));

        mayFinish[2].countDown();
        thirdRefresh.get(10, TimeUnit.SECONDS);
        assertFalse(store.wasLastRefreshComplete());
        mayFinish[1].countDown();
        secondRefresh.get(10, TimeUnit.SECONDS);

        assertFalse(store.wasLastRefreshComplete());
    }

    @Test
    public void wasLastRefreshComplete_isFalseWhenAnOlderRefreshAppliesAStaleLedgerIndex()
            throws Exception {
        setViewBlockIndex(UnsignedLong.fromLongBits(120));
        doCallRealMethod().when(store).updateKeyImages(any());
        AtomicInteger ledgerResponses = new AtomicInteger();
        when(ledgerClient.checkUtxoKeyImages(any())).thenAnswer(invocation ->
                Ledger.CheckKeyImagesResponse.newBuilder()
                        .setNumBlocks(ledgerResponses.getAndIncrement() == 0 ? 101 : 121)
                        .setGlobalTxoCount(1)
                        .build());
        CountDownLatch olderHasResponse = new CountDownLatch(1);
        CountDownLatch olderMayApply = new CountDownLatch(1);
        AtomicInteger applies = new AtomicInteger();
        doAnswer(invocation -> {
            if (applies.getAndIncrement() == 0) {
                olderHasResponse.countDown();
                assertTrue(olderMayApply.await(10, TimeUnit.SECONDS));
            }
            return invocation.callRealMethod();
        }).when(store).updateTxOutsSpentState(any(), any());
        Future<Void> olderRefresh = startRefresh();
        assertTrue(olderHasResponse.await(10, TimeUnit.SECONDS));

        store.refresh(viewClient, ledgerClient, blockClient);
        assertFalse(store.wasLastRefreshComplete());
        olderMayApply.countDown();
        ExecutionException failure = assertThrows(ExecutionException.class,
                () -> olderRefresh.get(10, TimeUnit.SECONDS));

        assertTrue(failure.getCause() instanceof FogSyncException);
        assertFalse(store.wasLastRefreshComplete());
    }
}
