package com.eurobuddha.wallet;
import java.util.*;
import org.json.JSONObject;
import org.junit.Test;
import org.minima.objects.base.MiniData;
import org.minima.objects.base.MiniNumber;
import org.minima.objects.mmr.MMREntryNumber;
import static org.junit.Assert.*;

/** Public fixture seed and in-memory persistence; never uses a real wallet or node. */
public class SweepPendingTest {
    static class Store implements SeedVault.BlobStore {
        String value;boolean fail;
        public boolean contains(){return value!=null;}public String read(){return value;}
        public void write(String next){if(fail)throw new IllegalStateException("disk fixture failed");value=next;}
    }
    static TxnFactory.BuiltTxn built(){
        WalletCore wallet=new WalletCore("public sweep pending fixture",new TxnFactoryTest.InMemoryKeyUses());
        TxnFactory.InputCoin input=new TxnFactory.InputCoin(new MiniData("0x"+"12".repeat(32)),wallet.getAddress(0).getAddressData(),MiniNumber.ONE,
            TxnFactory.TOKEN_MINIMA,new MMREntryNumber(1),new MiniNumber(100),true,new ArrayList<>(),null,0);
        return new TxnFactory(wallet).buildWholeTransfer(input,wallet.getAddress(1).getAddressData().to0xString(),"sweep_fixture");
    }
    static String proof="0x"+"34".repeat(32);
    static JSONObject receipt(TxnFactory.BuiltTxn built)throws Exception{
        return new JSONObject().put("status",true).put("response",new JSONObject().put("txpowid",proof)
            .put("body",new JSONObject().put("txn",new JSONObject().put("transactionid",built.getTransactionID().to0xString()))));
    }
    static JSONObject inclusion()throws Exception{return new JSONObject().put("status",true).put("response",new JSONObject()
        .put("found",true).put("blockid","0x"+"56".repeat(32)).put("block","100").put("tip","103").put("confirmations","3"));}
    @Test public void restartPreservesInputsAndByteIdenticalSignedTransaction(){
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        SweepPending restarted=new SweepPending(store);
        assertEquals(Collections.singleton("0x"+"12".repeat(32)),restarted.coins());
        assertEquals("",restarted.transactions().get(built.getTransactionID().to0xString()));
        assertEquals(built.getImportHex(),restarted.savedTransactions().get(0).getImportHex());
        assertThrows(IllegalStateException.class,()->restarted.reserve(built));
    }
    @Test public void failedCommitCannotReportReservation(){Store store=new Store();store.fail=true;assertThrows(IllegalStateException.class,()->new SweepPending(store).reserve(built()));assertNull(store.value);}
    @Test public void malformedStorageFailsClosed(){Store store=new Store();for(String raw:new String[]{"", "null", "{} garbage","[]","{\"bad\":{}}"}){store.value=raw;assertThrows(IllegalStateException.class,()->new SweepPending(store).coins());}}
    @Test public void receiptMustMatchExactSignedTransaction()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        JSONObject wrong=receipt(built);wrong.getJSONObject("response").getJSONObject("body").getJSONObject("txn").put("transactionid",proof);
        assertThrows(IllegalStateException.class,()->pending.receipt(built.getTransactionID().to0xString(),wrong));
        assertEquals("",pending.transactions().get(built.getTransactionID().to0xString()));
        pending.receipt(built.getTransactionID().to0xString(),receipt(built));assertEquals(proof,pending.transactions().get(built.getTransactionID().to0xString()));
    }
    @Test public void onlyStrictOnchainEvidenceReleasesReservation()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();String id=built.getTransactionID().to0xString();pending.reserve(built);pending.receipt(id,receipt(built));
        JSONObject weak=inclusion();weak.getJSONObject("response").put("confirmations","2").put("tip","102");
        assertThrows(IllegalStateException.class,()->pending.confirmed(id,proof,weak));assertFalse(pending.coins().isEmpty());
        pending.confirmed(id,proof,inclusion());assertTrue(new SweepPending(store).coins().isEmpty());
    }
    @Test public void malformedInclusionNeverConfirms()throws Exception{
        for(String field:new String[]{"block","tip","confirmations","blockid","found"}){
            JSONObject reply=inclusion();reply.getJSONObject("response").remove(field);assertFalse(SweepPending.included(reply));
        }
        JSONObject stringStatus=inclusion().put("status","true");assertFalse(SweepPending.included(stringStatus));
        JSONObject inconsistent=inclusion();inconsistent.getJSONObject("response").put("tip","999");assertFalse(SweepPending.included(inconsistent));
        assertFalse(SweepPending.included(new JSONObject().put("status",true).put("response",new org.json.JSONArray())));
    }
    @Test public void failedConfirmationCommitRetainsPending()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();String id=built.getTransactionID().to0xString();pending.reserve(built);pending.receipt(id,receipt(built));
        store.fail=true;assertThrows(IllegalStateException.class,()->pending.confirmed(id,proof,inclusion()));assertFalse(new SweepPending(store).coins().isEmpty());
    }
    @Test public void savedPayloadTamperingCannotBeReplayed()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        JSONObject root=new JSONObject(store.value);root.getJSONObject(built.getTransactionID().to0xString()).put("signed",built.getImportHex()+"00");store.value=root.toString();
        assertThrows(IllegalStateException.class,pending::savedTransactions);
    }
    static JSONObject sizeRefusal(TxnFactory.BuiltTxn built)throws Exception {
        return new JSONObject().put("command","txnpost").put("params",new JSONObject().put("id",built.getID()))
            .put("status",false).put("pending",false).put("error","TxPoW size too large.. 71234/65536");
    }
    @Test public void exactPreMiningSizeRejectionReleasesOnlyItsSavedAttempt()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        pending.rejectedSize(built,sizeRefusal(built));assertTrue(new SweepPending(store).coins().isEmpty());
        assertTrue(new SweepPending(store).savedTransactions().isEmpty());
    }
    @Test public void failedSizeRejectionCommitKeepsOriginalBytesReserved()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);store.fail=true;
        assertThrows(IllegalStateException.class,()->pending.rejectedSize(built,sizeRefusal(built)));
        assertEquals(built.getImportHex(),new SweepPending(store).savedTransactions().get(0).getImportHex());
    }
    @Test public void sizeRejectionCannotReleaseAcceptedOrMismatchedAttempt()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        JSONObject wrong=sizeRefusal(built);wrong.getJSONObject("params").put("id","another_attempt");
        assertThrows(IllegalStateException.class,()->pending.rejectedSize(built,wrong));
        pending.receipt(built.getTransactionID().to0xString(),receipt(built));
        assertThrows(IllegalStateException.class,()->pending.rejectedSize(built,sizeRefusal(built)));
        assertFalse(pending.coins().isEmpty());
    }

    /** The output coin id is Minima's own calculateCoinID(first input, k): real-node vector from PandaMinima 2.2.172. */
    @Test public void outputCoinIdMatchesTheRealNodeVector(){
        assertEquals("0x572A25733E157136F39149336EF16AA58A788CF4AD2E9B91E500FDA2BF470422",new org.minima.objects.Transaction()
            .calculateCoinID(new MiniData("0x5A6E05A5CBA011E0CDE976BC85E777CD8F491489AC1F2C46F793E6BF5D3F490C"),0).to0xString());
        TxnFactory.BuiltTxn built=built();List<SweepPending.Expected> out=SweepPending.expectedOutputs(built.getTransaction());
        assertEquals(1,out.size());
        assertEquals(built.getTransaction().calculateCoinID(new MiniData("0x"+"12".repeat(32)),0).to0xString(),out.get(0).coinid);
        assertEquals(built.getTransaction().getAllOutputs().get(0).getAddress().to0xString(),out.get(0).address);
        assertEquals("0x00",out.get(0).tokenid);assertEquals(0,out.get(0).amount.compareTo(java.math.BigDecimal.ONE));
    }
    static JSONObject tip(String block)throws Exception{return new JSONObject().put("status",true).put("response",new JSONObject().put("block",block));}
    static Map<String,JSONObject> coinReply(SweepPending.Expected e,String created,Object spent,String address,String token,String amount)throws Exception{
        Map<String,JSONObject> m=new HashMap<>();
        m.put(e.coinid,new JSONObject().put("status",true).put("response",new org.json.JSONArray().put(new JSONObject()
            .put("coinid",e.coinid).put("address",address).put("tokenid",token).put("amount",amount).put("created",created).put("spent",spent))));
        return m;
    }
    @Test public void outputEvidenceNeedsTheExactCoinAtDepth()throws Exception{
        TxnFactory.BuiltTxn built=built();List<SweepPending.Expected> out=SweepPending.expectedOutputs(built.getTransaction());SweepPending.Expected e=out.get(0);
        assertTrue(SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"100",false,e.address,"0x00","1")));
        assertFalse("2 deep",SweepPending.outputsIncluded(out,tip("102"),coinReply(e,"100",false,e.address,"0x00","1")));
        assertFalse("spent",SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"100",true,e.address,"0x00","1")));
        assertFalse("address",SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"100",false,"0x"+"AB".repeat(32),"0x00","1")));
        assertFalse("token",SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"100",false,e.address,"0x"+"CD".repeat(32),"1")));
        assertFalse("amount",SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"100",false,e.address,"0x00","0.9")));
        assertFalse("created 0",SweepPending.outputsIncluded(out,tip("103"),coinReply(e,"0",false,e.address,"0x00","1")));
        assertFalse("no coin",SweepPending.outputsIncluded(out,tip("103"),new HashMap<>()));
        assertFalse("bad tip",SweepPending.outputsIncluded(out,new JSONObject().put("status",false),coinReply(e,"100",false,e.address,"0x00","1")));
        Map<String,JSONObject> two=coinReply(e,"100",false,e.address,"0x00","1");two.get(e.coinid).getJSONArray("response").put(new JSONObject());
        assertFalse("two coins",SweepPending.outputsIncluded(out,tip("103"),two));
    }
    @Test public void outputEvidenceReleasesWithoutAnyTxpowId()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();String id=built.getTransactionID().to0xString();pending.reserve(built);
        SweepPending.Expected e=pending.expectedOutputs(id).get(0);
        assertThrows(IllegalStateException.class,()->pending.confirmedByOutputs(id,tip("102"),coinReply(e,"100",false,e.address,"0x00","1")));
        assertFalse(pending.coins().isEmpty());
        pending.confirmedByOutputs(id,tip("103"),coinReply(e,"100",false,e.address,"0x00","1"));
        assertTrue(new SweepPending(store).coins().isEmpty());assertTrue(pending.expectedOutputs(id).isEmpty());
    }
    /** 2.2.227: Forget needs, for every input, a tracked address AND no unspent coin; anything else keeps the record. */
    @Test public void forgetNeedsEvidenceThatEveryInputIsSpent()throws Exception{
        Store store=new Store();SweepPending pending=new SweepPending(store);TxnFactory.BuiltTxn built=built();pending.reserve(built);
        String id=built.getTransactionID().to0xString();
        org.minima.objects.Coin in=built.getTransaction().getAllInputs().get(0);
        String coin=in.getCoinID().to0xString().toLowerCase(Locale.ROOT),addr=in.getAddress().to0xString();
        JSONObject spent=new JSONObject().put("status",true).put("response",new org.json.JSONArray());
        JSONObject unspent=new JSONObject().put("status",true).put("response",new org.json.JSONArray().put(new JSONObject().put("coinid",coin)));
        JSONObject tracked=new JSONObject().put("status",true).put("response",new JSONObject().put("address",addr.toLowerCase(Locale.ROOT)));
        JSONObject untracked=new JSONObject().put("status",false).put("error","Script with that address not found");
        JSONObject otherAddress=new JSONObject().put("status",true).put("response",new JSONObject().put("address","0x"+"AB".repeat(32)));
        JSONObject failed=new JSONObject().put("status",false);
        // still unspent, address not tracked (a reset node says "no coin" for coins it does not track), wrong address,
        // a failed coin query, no reply at all: every one keeps the record
        for(JSONObject[] r:new JSONObject[][]{{unspent,tracked},{spent,untracked},{spent,otherAddress},{failed,tracked}}){
            Map<String,JSONObject> c=new HashMap<>(),a=new HashMap<>();c.put(coin,r[0]);a.put(coin,r[1]);
            assertThrows(IllegalStateException.class,()->pending.forgetSpent(id,c,a));
            assertFalse(new SweepPending(store).coins().isEmpty());
        }
        assertThrows(IllegalStateException.class,()->pending.forgetSpent(id,new HashMap<>(),new HashMap<>()));
        assertFalse(SweepPending.inputsSpent(new ArrayList<>(),new HashMap<>(),new HashMap<>()));
        Map<String,JSONObject> c=new HashMap<>(),a=new HashMap<>();c.put(coin,spent);a.put(coin,tracked);
        pending.forgetSpent(id,c,a);
        assertTrue(new SweepPending(store).coins().isEmpty());assertTrue(new SweepPending(store).transactions().isEmpty());
    }
}
