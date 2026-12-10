// Copyright (c) 2020-2026 MobileCoin. All rights reserved.

package com.mobilecoin.lib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.mobilecoin.lib.exceptions.FogSyncException;
import com.mobilecoin.lib.exceptions.InsufficientFundsException;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockedStatic;
import org.robolectric.RobolectricTestRunner;

import java.math.BigInteger;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

@RunWith(RobolectricTestRunner.class)
public class MobileCoinClientFogSyncTest {

    private TxOutStore txOutStore;
    private AttestedViewClient viewClient;
    private AttestedLedgerClient ledgerClient;
    private FogBlockClient fogBlockClient;
    private MobileCoinClient client;

    @Before
    public void setUp() throws Exception {
        txOutStore = mock(TxOutStore.class);
        viewClient = mock(AttestedViewClient.class);
        ledgerClient = mock(AttestedLedgerClient.class);
        fogBlockClient = mock(FogBlockClient.class);
        BlockchainClient blockchainClient = mock(BlockchainClient.class);
        when(txOutStore.getSyncedTxOuts()).thenReturn(Collections.emptySet());
        when(txOutStore.getUnspentTxOuts()).thenReturn(Collections.emptySet());
        when(blockchainClient.getOrFetchMinimumFee(TokenId.MOB))
                .thenReturn(Amount.ofMOB(BigInteger.ONE));
        client = new MobileCoinClient(
                mock(AccountKey.class),
                txOutStore,
                mock(ClientConfig.class),
                null,
                mock(FogReportsManager.class),
                fogBlockClient,
                mock(FogUntrustedClient.class),
                viewClient,
                ledgerClient,
                mock(AttestedConsensusClient.class),
                blockchainClient
        );
    }

    @Test
    public void getAllUnspentTxOuts_doesNotRefreshASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);
        Set<OwnedTxOut> unspent = new HashSet<>();
        unspent.add(mock(OwnedTxOut.class));
        when(txOutStore.getUnspentTxOuts()).thenReturn(unspent);

        assertEquals(unspent, client.getAllUnspentTxOuts());

        verify(txOutStore, never()).refresh(any(), any(), any());
    }

    @Test
    public void getAllUnspentTxOuts_refreshesANeverSyncedStoreOnce() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(false);

        client.getAllUnspentTxOuts();

        verify(txOutStore, times(1)).refresh(viewClient, ledgerClient, fogBlockClient);
    }

    @Test
    public void requiresDefragmentation_doesNotRefreshASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);

        assertThrows(InsufficientFundsException.class,
                () -> client.requiresDefragmentation(Amount.ofMOB(BigInteger.ONE)));

        verify(txOutStore, never()).refresh(any(), any(), any());
    }

    @Test
    public void estimateTotalFee_doesNotRefreshASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);

        assertThrows(InsufficientFundsException.class,
                () -> client.estimateTotalFee(Amount.ofMOB(BigInteger.ONE)));

        verify(txOutStore, never()).refresh(any(), any(), any());
    }

    @Test
    public void prepareTransaction_doesNotRefreshASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);

        assertThrows(InsufficientFundsException.class, () -> client.prepareTransaction(
                mock(PublicAddress.class),
                Amount.ofMOB(BigInteger.ONE),
                Amount.ofMOB(BigInteger.ONE),
                mock(TxOutMemoBuilder.class),
                mock(Rng.class)));

        verify(txOutStore, never()).refresh(any(), any(), any());
    }

    @Test
    public void defragmentAccount_doesNotRefreshASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);

        try (MockedStatic<TxOutMemoBuilder> memoBuilder = mockStatic(TxOutMemoBuilder.class)) {
            assertThrows(InsufficientFundsException.class, () -> client.defragmentAccount(
                    Amount.ofMOB(BigInteger.ONE),
                    mock(DefragmentationDelegate.class),
                    false,
                    mock(Rng.class)));
        }

        verify(txOutStore, never()).refresh(any(), any(), any());
    }

    @Test
    public void estimateTotalFee_refreshesAStoreWhoseRefreshThrew() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(false);
        doThrow(new FogSyncException("out of sync"))
                .when(txOutStore).refresh(any(), any(), any());

        assertThrows(FogSyncException.class,
                () -> client.estimateTotalFee(Amount.ofMOB(BigInteger.ONE)));
        assertThrows(FogSyncException.class,
                () -> client.estimateTotalFee(Amount.ofMOB(BigInteger.ONE)));

        verify(txOutStore, times(2)).refresh(viewClient, ledgerClient, fogBlockClient);
    }

    @Test
    public void prepareTransaction_refreshesAStoreWhoseRefreshThrew() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(false);
        doThrow(new FogSyncException("out of sync"))
                .when(txOutStore).refresh(any(), any(), any());

        assertThrows(FogSyncException.class, () -> client.prepareTransaction(
                mock(PublicAddress.class),
                Amount.ofMOB(BigInteger.ONE),
                Amount.ofMOB(BigInteger.ONE),
                mock(TxOutMemoBuilder.class),
                mock(Rng.class)));

        verify(txOutStore, times(1)).refresh(viewClient, ledgerClient, fogBlockClient);
    }

    @Test
    public void defragmentAccount_refreshesAStoreWhoseRefreshThrew() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(false);
        doThrow(new FogSyncException("out of sync"))
                .when(txOutStore).refresh(any(), any(), any());

        try (MockedStatic<TxOutMemoBuilder> memoBuilder = mockStatic(TxOutMemoBuilder.class)) {
            assertThrows(FogSyncException.class, () -> client.defragmentAccount(
                    Amount.ofMOB(BigInteger.ONE),
                    mock(DefragmentationDelegate.class),
                    false,
                    mock(Rng.class)));
        }

        verify(txOutStore, times(1)).refresh(viewClient, ledgerClient, fogBlockClient);
    }

    @Test
    public void getAccountSnapshot_refreshesASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);
        when(txOutStore.getCurrentBlockIndex()).thenReturn(UnsignedLong.TEN);

        assertNotNull(client.getAccountSnapshot());

        verify(txOutStore, times(1)).refresh(viewClient, ledgerClient, fogBlockClient);
    }

    @Test
    public void getAccountActivity_refreshesASyncedStore() throws Exception {
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);
        when(txOutStore.getCurrentBlockIndex()).thenReturn(UnsignedLong.TEN);

        client.getAccountActivity();

        verify(txOutStore, times(1)).refresh(viewClient, ledgerClient, fogBlockClient);
    }
}
