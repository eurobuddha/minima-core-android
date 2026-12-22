package com.eurobuddha.wallet;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.*;
import org.json.JSONObject;
import org.json.JSONArray;

/** App-private pending sweep records. Reuses the vault's acknowledged BlobStore boundary.
 * Signed bytes contain public transaction data only. A timeout never releases inputs. */
final class SweepPending {
    private final SeedVault.BlobStore store;
    SweepPending(SeedVault.BlobStore store){this.store=store;}
    SweepPending(Context context){this(new SeedVault.BlobStore(){
        final SharedPreferences prefs=context.getApplicationContext().getSharedPreferences("wallet_sweep_pending",Context.MODE_PRIVATE);
        public boolean contains(){return prefs.contains("records");}
        public String read(){return prefs.getString("records",null);}
        public void write(String value){
            String previous=read();
            if(!prefs.edit().putString("records",value).commit()){
                // SharedPreferences may update memory even if disk commit fails (SalonStore rule).
                prefs.edit().putString("records",previous).commit();
                throw new IllegalStateException("Could not save pending sweep");
            }
        }
    });}
    private static List<String> keys(JSONObject object){
        List<String> keys=new ArrayList<>();java.util.Iterator<String> it=object.keys();while(it.hasNext())keys.add(it.next());return keys;
    }
    List<TxnFactory.BuiltTxn> savedTransactions(){synchronized(SweepPending.class){
        List<TxnFactory.BuiltTxn> result=new ArrayList<>();JSONObject root=read();
        for(String id:keys(root))try{
            JSONObject saved=root.getJSONObject(id);
            org.minima.objects.base.MiniData data=new org.minima.objects.base.MiniData(saved.getString("signed"));
            org.minima.database.userprefs.txndb.TxnRow row=org.minima.database.userprefs.txndb.TxnRow.convertMiniDataVersion(data);
            if(row==null||!data.isEqual(org.minima.objects.base.MiniData.getMiniDataVersion(row))
                ||!row.getID().matches("[A-Za-z0-9_]+")||!id.equalsIgnoreCase(row.getTransaction().getTransactionID().to0xString()))throw new IllegalStateException();
            Set<String> expected=new HashSet<>(),actual=new HashSet<>();JSONArray ids=saved.getJSONArray("coins");
            for(int i=0;i<ids.length();i++)expected.add(ids.getString(i).toLowerCase(Locale.ROOT));
            for(org.minima.objects.Coin coin:row.getTransaction().getAllInputs())if(!actual.add(coin.getCoinID().to0xString().toLowerCase(Locale.ROOT)))throw new IllegalStateException();
            if(!actual.equals(expected)||row.getWitness().getAllSignatures().isEmpty())throw new IllegalStateException();
            result.add(new TxnFactory.BuiltTxn(row.getID(),row.getTransaction(),row.getWitness(),data,row.getWitness().getAllSignatures().size()));
        }catch(Exception error){throw new IllegalStateException("Saved sweep transaction is unreadable",error);}
        return result;
    }}
    private JSONObject read(){
        try {
            String raw=store.read();if(raw==null){if(store.contains())throw new IllegalStateException();return new JSONObject();}
            org.json.JSONTokener input=new org.json.JSONTokener(raw);Object value=input.nextValue();
            while(input.more())if(!Character.isWhitespace(input.next()))throw new IllegalStateException();
            if(!(value instanceof JSONObject))throw new IllegalStateException();
            JSONObject root=(JSONObject)value;
            for(String id:keys(root)){
                if(!validId(id))throw new IllegalStateException();JSONObject row=root.getJSONObject(id);
                JSONArray coins=row.getJSONArray("coins");if(coins.length()==0)throw new IllegalStateException();
                Set<String> seen=new HashSet<>();
                for(int i=0;i<coins.length();i++){String coin=coins.getString(i);if(!validId(coin)||!seen.add(coin.toLowerCase(Locale.ROOT)))throw new IllegalStateException();}
                if(!(row.get("signed") instanceof String)||!row.getString("signed").matches("0x[0-9a-fA-F]+"))throw new IllegalStateException();
                String proof=row.getString("txpow");if(!proof.isEmpty()&&!validId(proof))throw new IllegalStateException();
            }
            return root;
        }catch(Exception error){throw new IllegalStateException("Pending sweep record is unreadable",error);}
    }
    Set<String> coins(){synchronized(SweepPending.class){
        Set<String> result=new HashSet<>();JSONObject root=read();
        for(String id:keys(root)){JSONArray a=root.optJSONObject(id).optJSONArray("coins");for(int i=0;i<a.length();i++)result.add(a.optString(i).toLowerCase(Locale.ROOT));}
        return result;
    }}
    Map<String,String> transactions(){synchronized(SweepPending.class){
        Map<String,String> result=new LinkedHashMap<>();JSONObject root=read();
        for(String id:keys(root))result.put(id,root.optJSONObject(id).optString("txpow"));return result;
    }}
    void reserve(TxnFactory.BuiltTxn built){synchronized(SweepPending.class){try{
        JSONObject root=read();String id=built.getTransactionID().to0xString();JSONArray coins=new JSONArray();Set<String> pending=coins();
        for(org.minima.objects.Coin coin:built.getTransaction().getAllInputs()){
            String coinId=coin.getCoinID().to0xString();if(pending.contains(coinId.toLowerCase(Locale.ROOT)))throw new IllegalStateException("Coin already has a pending sweep");coins.put(coinId);
        }
        if(coins.length()==0||root.has(id))throw new IllegalStateException("Invalid sweep transaction");
        root.put(id,new JSONObject().put("coins",coins).put("signed",built.getImportHex()).put("txpow",""));
        String saved=root.toString();
        if(saved.length()>8*1024*1024)throw new IllegalStateException("Confirm the pending batches before preparing more");
        store.write(saved);
    }catch(org.json.JSONException error){throw new IllegalStateException(error);}}}
    /** Called only for the first submission's exact pre-mining rejection, never a replay. */
    void rejectedSize(TxnFactory.BuiltTxn built,JSONObject reply){synchronized(SweepPending.class){try{
        if(!com.eurobuddha.wallet.comms.NodeLink.isSizeRefusal(reply,built.getID()))throw new IllegalStateException("Not a definite size rejection");
        JSONObject root=read();String id=built.getTransactionID().to0xString();JSONObject row=root.getJSONObject(id);
        if(!row.getString("txpow").isEmpty()||!built.getImportHex().equals(row.getString("signed")))throw new IllegalStateException("Sweep attempt changed");
        root.remove(id);store.write(root.toString());
    }catch(org.json.JSONException error){throw new IllegalStateException(error);}}}
    void receipt(String transaction,JSONObject reply){synchronized(SweepPending.class){try{
        String proof=receiptId(transaction,reply);JSONObject root=read();JSONObject row=root.getJSONObject(transaction);
        row.put("txpow",proof);store.write(root.toString());
    }catch(org.json.JSONException error){throw new IllegalStateException(error);}}}
    void confirmed(String transaction,String proof,JSONObject reply){synchronized(SweepPending.class){
        if(!included(reply))throw new IllegalStateException("Sweep inclusion not confirmed");
        JSONObject root=read();JSONObject row=root.optJSONObject(transaction);
        if(row==null||!proof.equalsIgnoreCase(row.optString("txpow"))||!validId(proof))throw new IllegalStateException("Sweep receipt changed");
        root.remove(transaction);store.write(root.toString());
    }}
    /** One coin a saved sweep creates, known before it posts. */
    static final class Expected {
        final String coinid,address,tokenid;final java.math.BigDecimal amount;
        Expected(String coinid,String address,String tokenid,java.math.BigDecimal amount){this.coinid=coinid;this.address=address;this.tokenid=tokenid;this.amount=amount;}
    }
    /** The output coins of a signed sweep: Minima's own Transaction.calculateCoinID(first input's coin id, k), the id
     *  the chain gives output k (checked on a real node, PandaMinima 2.2.172: first input
     *  0x5A6E05A5CBA011E0CDE976BC85E777CD8F491489AC1F2C46F793E6BF5D3F490C, output 0 →
     *  0x572A25733E157136F39149336EF16AA58A788CF4AD2E9B91E500FDA2BF470422). Zero-amount outputs are left out. */
    static List<Expected> expectedOutputs(org.minima.objects.Transaction txn){
        List<org.minima.objects.Coin> inputs=txn.getAllInputs(),outputs=txn.getAllOutputs();
        if(inputs.isEmpty()||outputs.isEmpty())throw new IllegalStateException("Sweep has no inputs or outputs");
        org.minima.objects.base.MiniData first=inputs.get(0).getCoinID();List<Expected> result=new ArrayList<>();
        for(int k=0;k<outputs.size();k++){
            org.minima.objects.Coin out=outputs.get(k);java.math.BigDecimal amount=new java.math.BigDecimal(out.getAmount().toString());
            if(amount.signum()<=0)continue;
            result.add(new Expected(txn.calculateCoinID(first,k).to0xString(),out.getAddress().to0xString(),out.getTokenID().to0xString(),amount));
        }
        if(result.isEmpty())throw new IllegalStateException("Sweep creates no coins");
        return result;
    }
    /** The saved signed transaction's expected outputs (empty if the record is gone). */
    List<Expected> expectedOutputs(String transaction){synchronized(SweepPending.class){
        for(TxnFactory.BuiltTxn built:savedTransactions())
            if(transaction.equalsIgnoreCase(built.getTransactionID().to0xString()))return expectedOutputs(built.getTransaction());
        return new ArrayList<>();
    }}
    /** Inclusion from the exact outputs: every expected coin is returned by `coins coinid:` as exactly one coin, unspent,
     *  with the same id, address, token and raw amount, created at least 3 blocks below the `block` tip. The txpow id the
     *  post reply gave can change when the transaction is mined, so this needs no txpow id. */
    static boolean outputsIncluded(List<Expected> expected,JSONObject blockReply,Map<String,JSONObject> coinReplies){try{
        if(expected==null||expected.isEmpty()||blockReply==null||!Boolean.TRUE.equals(blockReply.opt("status")))return false;
        JSONObject tip=blockReply.optJSONObject("response");if(tip==null||!(tip.opt("block") instanceof String)||!tip.getString("block").matches("[0-9]{1,18}"))return false;
        long top=Long.parseLong(tip.getString("block"));
        for(Expected e:expected){
            JSONObject r=coinReplies.get(e.coinid);if(r==null||!Boolean.TRUE.equals(r.opt("status")))return false;
            JSONArray list=r.optJSONArray("response");if(list==null||list.length()!=1)return false;
            JSONObject c=list.optJSONObject(0);if(c==null)return false;
            Object spent=c.opt("spent");if(!(Boolean.FALSE.equals(spent)||"false".equals(spent)))return false;
            if(!e.coinid.equalsIgnoreCase(c.optString("coinid"))||!e.address.equalsIgnoreCase(c.optString("address"))
                ||!e.tokenid.equalsIgnoreCase(c.optString("tokenid")))return false;
            if(new java.math.BigDecimal(c.optString("amount")).compareTo(e.amount)!=0)return false;
            String created=c.optString("created");if(!created.matches("[0-9]{1,18}")||Long.parseLong(created)<=0||top-Long.parseLong(created)<3)return false;
        }
        return true;
    }catch(RuntimeException|org.json.JSONException invalid){return false;}}
    /** Release a sweep whose exact outputs are on chain (see outputsIncluded), whether or not a txpow id was kept. */
    void confirmedByOutputs(String transaction,JSONObject blockReply,Map<String,JSONObject> coinReplies){synchronized(SweepPending.class){
        if(!outputsIncluded(expectedOutputs(transaction),blockReply,coinReplies))throw new IllegalStateException("Sweep outputs not confirmed");
        JSONObject root=read();if(!root.has(transaction))throw new IllegalStateException("Sweep record changed");
        root.remove(transaction);store.write(root.toString());
    }}
    /** 2.2.227 (owner decision, PandaMinima "Forget"): a record keeps its input coins from being signed a second time
     *  (a new signature on a spent-once WOTS key). It may be dropped only with evidence that every input is spent:
     *  the node tracks the input's address (`scripts address:` answers with that address) AND lists no unspent coin
     *  with that id (`coins relevant:true coinid:` answers status true with an empty list). Inputs come from the saved,
     *  verified signed bytes, never from the caller. */
    static boolean inputsSpent(List<org.minima.objects.Coin> inputs,Map<String,JSONObject> coinReplies,Map<String,JSONObject> scriptReplies){
        if(inputs==null||inputs.isEmpty())return false;
        for(org.minima.objects.Coin input:inputs){
            String coin=input.getCoinID().to0xString(),address=input.getAddress().to0xString();
            JSONObject c=coinReplies.get(coin.toLowerCase(Locale.ROOT)),a=scriptReplies.get(coin.toLowerCase(Locale.ROOT));
            if(c==null||a==null||!Boolean.TRUE.equals(c.opt("status"))||!Boolean.TRUE.equals(a.opt("status")))return false;
            Object list=c.opt("response");if(!(list instanceof JSONArray)||((JSONArray)list).length()!=0)return false;
            JSONObject script=a.optJSONObject("response");
            if(script==null||!address.equalsIgnoreCase(script.optString("address","")))return false;
        }
        return true;
    }
    /** The inputs of one saved record, read from its verified signed bytes (empty when there is no such record). */
    List<org.minima.objects.Coin> inputs(String transaction){synchronized(SweepPending.class){
        for(TxnFactory.BuiltTxn built:savedTransactions())
            if(transaction.equalsIgnoreCase(built.getTransactionID().to0xString()))return new ArrayList<>(built.getTransaction().getAllInputs());
        return new ArrayList<>();
    }}
    /** Drop a record only when {@link #inputsSpent} proves every input is spent. */
    void forgetSpent(String transaction,Map<String,JSONObject> coinReplies,Map<String,JSONObject> scriptReplies){synchronized(SweepPending.class){
        if(!inputsSpent(inputs(transaction),coinReplies,scriptReplies))throw new IllegalStateException("A sweep input is not proven spent");
        JSONObject root=read();root.remove(transaction);store.write(root.toString());
    }}
    static boolean validId(String id){return id!=null&&id.matches("0x[0-9a-fA-F]{64}")&&new java.math.BigInteger(id.substring(2),16).signum()>0;}
    /** Reuse NFT wallet's exact transaction identity and strict current-chain depth checks. */
    static String receiptId(String transaction,JSONObject reply){
        if(reply==null||!Boolean.TRUE.equals(reply.opt("status")))throw new IllegalStateException("Invalid sweep receipt");
        JSONObject value=reply.optJSONObject("response");
        if(value==null||(value.has("txnpost")&&!Boolean.TRUE.equals(value.opt("txnpost"))))throw new IllegalStateException("Invalid sweep receipt");
        JSONObject proof=value.optJSONObject("txpow");if(proof==null)proof=value;
        JSONObject body=proof.optJSONObject("body"),txn=body==null?null:body.optJSONObject("txn");
        String id=proof.optString("txpowid");
        if(!validId(transaction)||!validId(id)||txn==null||!transaction.equalsIgnoreCase(txn.optString("transactionid")))throw new IllegalStateException("Sweep receipt does not match signed transaction");
        return id;
    }
    static boolean included(JSONObject reply){try{
        if(reply==null||!Boolean.TRUE.equals(reply.opt("status")))return false;
        JSONObject value=reply.optJSONObject("response");if(value==null||!Boolean.TRUE.equals(value.opt("found"))||!validId(value.optString("blockid")))return false;
        java.math.BigInteger[] n=new java.math.BigInteger[3];String[] names={"block","tip","confirmations"};
        for(int i=0;i<3;i++){Object raw=value.opt(names[i]);if(!(raw instanceof String)||!((String)raw).matches("[0-9]{1,30}"))return false;n[i]=new java.math.BigInteger((String)raw);}
        return n[0].signum()>0&&n[2].compareTo(java.math.BigInteger.valueOf(3))>=0&&n[1].subtract(n[0]).equals(n[2]);
    }catch(RuntimeException invalid){return false;}}
}
