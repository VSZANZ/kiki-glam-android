package nz.vishal.kikisglamstudio;

import android.app.Activity;
import android.webkit.JavascriptInterface;
import android.webkit.WebView;

import com.android.billingclient.api.AcknowledgePurchaseParams;
import com.android.billingclient.api.BillingClient;
import com.android.billingclient.api.BillingClient.BillingResponseCode;
import com.android.billingclient.api.BillingClient.ProductType;
import com.android.billingclient.api.BillingClientStateListener;
import com.android.billingclient.api.BillingFlowParams;
import com.android.billingclient.api.BillingResult;
import com.android.billingclient.api.PendingPurchasesParams;
import com.android.billingclient.api.ProductDetails;
import com.android.billingclient.api.Purchase;
import com.android.billingclient.api.PurchasesUpdatedListener;
import com.android.billingclient.api.QueryProductDetailsParams;
import com.android.billingclient.api.QueryProductDetailsResult;
import com.android.billingclient.api.QueryPurchasesParams;

import org.json.JSONObject;

import java.util.Collections;
import java.util.List;

/**
 * The one-time "Full game" purchase through Google Play Billing.
 * The game calls window.KikiStoreAndroid.query() / buy() / restore();
 * this class answers by calling window.kikiStore({...}) in the game.
 * Only whether the full game is owned, its price and a status word are passed to the game.
 */
public class FullGameStore implements PurchasesUpdatedListener {

    static final String PRODUCT_ID = "kiki_full_game";

    private final Activity activity;
    private final WebView web;
    private final BillingClient billing;
    private ProductDetails product;
    private boolean wantBuy;

    FullGameStore(Activity activity, WebView web) {
        this.activity = activity;
        this.web = web;
        billing = BillingClient.newBuilder(activity)
                .setListener(this)
                .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
                .enableAutoServiceReconnection()
                .build();
    }

    // ---- called by the game (from a background thread) ----
    @JavascriptInterface public void query()   { activity.runOnUiThread(() -> connect(this::refresh)); }
    @JavascriptInterface public void restore() { activity.runOnUiThread(() -> connect(this::refresh)); }
    @JavascriptInterface public void buy()     { activity.runOnUiThread(() -> { wantBuy = true; connect(this::refresh); }); }

    void end() { try { billing.endConnection(); } catch (Exception ignored) { } }

    // ---- Google Play ----
    private void connect(Runnable then) {
        if (billing.isReady()) { then.run(); return; }
        billing.startConnection(new BillingClientStateListener() {
            @Override public void onBillingSetupFinished(BillingResult r) {
                if (r.getResponseCode() == BillingResponseCode.OK) activity.runOnUiThread(then);
                else { wantBuy = false; send(null, "unavailable"); }
            }
            @Override public void onBillingServiceDisconnected() { }
        });
    }

    /** Looks up the price and whether the full game is already owned, then buys it if asked. */
    private void refresh() {
        QueryProductDetailsParams params = QueryProductDetailsParams.newBuilder()
                .setProductList(Collections.singletonList(QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(PRODUCT_ID).setProductType(ProductType.INAPP).build()))
                .build();
        billing.queryProductDetailsAsync(params, (BillingResult r, QueryProductDetailsResult res) -> {
            List<ProductDetails> list = res != null ? res.getProductDetailsList() : null;
            if (r.getResponseCode() == BillingResponseCode.OK && list != null && !list.isEmpty()) product = list.get(0);
            billing.queryPurchasesAsync(
                    QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build(),
                    (BillingResult pr, List<Purchase> purchases) -> {
                        boolean owned = handle(purchases);
                        if (pr.getResponseCode() != BillingResponseCode.OK) { wantBuy = false; send(null, "error"); return; }
                        send(owned, "ready");
                        if (wantBuy) { wantBuy = false; if (!owned) activity.runOnUiThread(this::launch); }
                    });
        });
    }

    private void launch() {
        if (product == null) { send(null, "unavailable"); return; }
        BillingFlowParams flow = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(Collections.singletonList(
                        BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(product).build()))
                .build();
        BillingResult r = billing.launchBillingFlow(activity, flow);
        if (r.getResponseCode() == BillingResponseCode.ITEM_ALREADY_OWNED) refresh();
        else if (r.getResponseCode() != BillingResponseCode.OK) send(null, "error");
    }

    @Override
    public void onPurchasesUpdated(BillingResult r, List<Purchase> purchases) {
        int code = r.getResponseCode();
        if (code == BillingResponseCode.OK) {
            boolean owned = handle(purchases);
            boolean pending = false;
            if (purchases != null) for (Purchase p : purchases)
                if (p.getProducts().contains(PRODUCT_ID) && p.getPurchaseState() == Purchase.PurchaseState.PENDING) pending = true;
            send(owned ? Boolean.TRUE : null, owned ? "ready" : pending ? "pending" : "ready");
        } else if (code == BillingResponseCode.USER_CANCELED) {
            send(null, "cancelled");
        } else if (code == BillingResponseCode.ITEM_ALREADY_OWNED) {
            activity.runOnUiThread(() -> connect(this::refresh));
        } else {
            send(null, "error");
        }
    }

    /** True when the full game is paid for. Acknowledges new purchases so Google doesn't refund them. */
    private boolean handle(List<Purchase> purchases) {
        boolean owned = false;
        if (purchases == null) return false;
        for (Purchase p : purchases) {
            if (!p.getProducts().contains(PRODUCT_ID)) continue;
            if (p.getPurchaseState() != Purchase.PurchaseState.PURCHASED) continue;
            owned = true;
            if (!p.isAcknowledged()) {
                billing.acknowledgePurchase(
                        AcknowledgePurchaseParams.newBuilder().setPurchaseToken(p.getPurchaseToken()).build(),
                        ack -> { });
            }
        }
        return owned;
    }

    private String price() {
        try {
            if (product == null) return null;
            List<ProductDetails.OneTimePurchaseOfferDetails> offers = product.getOneTimePurchaseOfferDetailsList();
            if (offers != null && !offers.isEmpty()) return offers.get(0).getFormattedPrice();
            ProductDetails.OneTimePurchaseOfferDetails one = product.getOneTimePurchaseOfferDetails();
            return one != null ? one.getFormattedPrice() : null;
        } catch (Exception e) { return null; }
    }

    /** owned: TRUE / FALSE, or null to leave it unchanged in the game. */
    private void send(Boolean owned, String state) {
        try {
            JSONObject m = new JSONObject();
            if (owned != null) m.put("owned", owned.booleanValue());
            String p = price();
            if (p != null) m.put("price", p);
            if (state != null) m.put("state", state);
            final String js = "window.kikiStore&&window.kikiStore(" + m + ")";
            activity.runOnUiThread(() -> web.evaluateJavascript(js, null));
        } catch (Exception ignored) { }
    }
}
