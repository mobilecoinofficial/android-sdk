// Copyright (c) 2020-2026 MobileCoin. All rights reserved.

package com.mobilecoin.lib;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.timeout;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import android.net.Uri;

import com.mobilecoin.lib.exceptions.NetworkException;
import com.mobilecoin.lib.network.NetworkResult;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.ArgumentCaptor;
import org.robolectric.RobolectricTestRunner;

import java.math.BigInteger;
import java.util.Collections;

import consensus_common.ConsensusCommon;

@RunWith(RobolectricTestRunner.class)
public class MobileCoinClientTombstoneTest {

    private TxOutStore txOutStore;
    private BlockchainClient blockchainClient;
    private FogReportsManager fogReportsManager;
    private MobileCoinClient client;

    @Before
    public void setUp() throws Exception {
        txOutStore = mock(TxOutStore.class);
        blockchainClient = mock(BlockchainClient.class);
        fogReportsManager = mock(FogReportsManager.class);
        AccountKey accountKey = mock(AccountKey.class);
        when(accountKey.getFogReportUri()).thenReturn(Uri.parse("fog://fog.example.com"));
        when(txOutStore.wasLastRefreshComplete()).thenReturn(true);
        client = new MobileCoinClient(
                accountKey,
                txOutStore,
                mock(ClientConfig.class),
                null,
                fogReportsManager,
                mock(FogBlockClient.class),
                mock(FogUntrustedClient.class),
                mock(AttestedViewClient.class),
                mock(AttestedLedgerClient.class),
                mock(AttestedConsensusClient.class),
                blockchainClient
        );
    }

    private void setBlockIndices(long storeIndex, long consensusIndex) throws Exception {
        when(txOutStore.getCurrentBlockIndex()).thenReturn(UnsignedLong.fromLongBits(storeIndex));
        when(blockchainClient.fetchLastBlockInfo()).thenReturn(
                ConsensusCommon.LastBlockInfoResponse.newBuilder()
                        .setIndex(consensusIndex)
                        .build());
    }

    private void prepareTransaction() throws Exception {
        client.prepareTransaction(
                mock(PublicAddress.class),
                Amount.ofMOB(BigInteger.ONE),
                Collections.<OwnedTxOut>emptyList(),
                Amount.ofMOB(BigInteger.ONE),
                mock(TxOutMemoBuilder.class),
                mock(Rng.class));
    }

    private UnsignedLong prepareAndCaptureTombstone() throws Exception {
        try {
            prepareTransaction();
        } catch (Exception | LinkageError ignored) {
        }
        ArgumentCaptor<UnsignedLong> tombstone = ArgumentCaptor.forClass(UnsignedLong.class);
        verify(fogReportsManager, timeout(5000)).fetchReports(
                any(), tombstone.capture(), any());
        return tombstone.getValue();
    }

    @Test
    public void prepareTransaction_tombstonesPastConsensusWhenTheStoreLags() throws Exception {
        setBlockIndices(10, 1000);

        assertEquals(UnsignedLong.fromLongBits(1050), prepareAndCaptureTombstone());
    }

    @Test
    public void prepareTransaction_tombstonesPastTheStoreWhenConsensusLags() throws Exception {
        setBlockIndices(2000, 1000);

        assertEquals(UnsignedLong.fromLongBits(2050), prepareAndCaptureTombstone());
    }

    @Test
    public void prepareTransaction_throwsNetworkExceptionWhenConsensusBlockInfoFails()
            throws Exception {
        setBlockIndices(10, 1000);
        when(blockchainClient.fetchLastBlockInfo()).thenThrow(
                new NetworkException(new NetworkResult(NetworkResult.ResultCode.UNAVAILABLE)));

        assertThrows(NetworkException.class, this::prepareTransaction);

        verify(fogReportsManager, never()).fetchReports(any(), any(), any());
    }
}
