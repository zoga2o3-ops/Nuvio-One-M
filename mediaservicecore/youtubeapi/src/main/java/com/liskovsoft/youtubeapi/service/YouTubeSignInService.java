package com.liskovsoft.youtubeapi.service;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import com.liskovsoft.mediaserviceinterfaces.SignInService;
import com.liskovsoft.mediaserviceinterfaces.oauth.Account;
import com.liskovsoft.sharedutils.helpers.Helpers;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.sharedutils.prefs.GlobalPreferences;
import com.liskovsoft.youtubeapi.auth.V2.AuthService;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.helpers.RetrofitOkHttpHelper;
import com.liskovsoft.googlecommon.service.oauth.YouTubeAccount;
import com.liskovsoft.youtubeapi.service.internal.YouTubeAccountManager;
import io.reactivex.Observable;

import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

public class YouTubeSignInService implements SignInService {
    private static final String TAG = YouTubeSignInService.class.getSimpleName();
    private static final long TOKEN_REFRESH_PERIOD_MS = 60 * 60 * 1_000; // NOTE: auth token max lifetime is 60 min
    private static YouTubeSignInService sInstance;
    private final YouTubeAccountManager mAccountManager;
    private String mCachedAuthorizationHeader;
    private long mCacheUpdateTime;

    private YouTubeSignInService() {
        mAccountManager = YouTubeAccountManager.instance(this);

        GlobalPreferences.setOnInit(() -> {
            mAccountManager.init();
            try {
                updateAuthHeadersIfNeeded();
            } catch (Exception e) {
                // Host not found
                e.printStackTrace();
            }
        });
    }

    /** See {@link YouTubeAccountManager#exportAccounts()}. */
    public String exportAccounts() {
        return mAccountManager.exportAccounts();
    }

    /** See {@link YouTubeAccountManager#importAccounts(String)}. */
    public void importAccounts(String data) {
        mAccountManager.importAccounts(data);
    }

    public static YouTubeSignInService instance() {
        if (sInstance == null) {
            sInstance = new YouTubeSignInService();
        }

        return sInstance;
    }

    @Override
    public Observable<String> signInObserve() {
        return mAccountManager.signInObserve();
    }

    /** See {@link YouTubeAccountManager.SignInGuard}. */
    public Observable<String> signInObserve(YouTubeAccountManager.SignInGuard guard) {
        return mAccountManager.signInObserve(guard);
    }

    /**
     * Starts a device sign-in by asking YouTube for a code. The caller owns the waiting loop, so
     * the sign-in can outlive the screen and resume from saved state after the app is closed.
     */
    public SignInCode requestSignInCode() {
        return mAccountManager.requestSignInCode();
    }

    /** One poll of a device sign-in. On {@link SignInPollState#APPROVED} the account is already saved. */
    public SignInPoll pollSignIn(String deviceCode, YouTubeAccountManager.SignInGuard guard, BooleanSupplier cancelled) {
        return mAccountManager.pollSignIn(deviceCode, guard, cancelled);
    }

    public static final class SignInCode {
        private final String mUserCode;
        private final String mDeviceCode;
        private final int mExpiresInSeconds;
        private final int mIntervalSeconds;

        public SignInCode(String userCode, String deviceCode, int expiresInSeconds, int intervalSeconds) {
            mUserCode = userCode;
            mDeviceCode = deviceCode;
            mExpiresInSeconds = expiresInSeconds;
            mIntervalSeconds = intervalSeconds;
        }

        public String getUserCode() {
            return mUserCode;
        }

        public String getDeviceCode() {
            return mDeviceCode;
        }

        public int getExpiresInSeconds() {
            return mExpiresInSeconds;
        }

        public int getIntervalSeconds() {
            return mIntervalSeconds;
        }
    }

    public enum SignInPollState { WAITING, SLOW_DOWN, APPROVED, DENIED, EXPIRED, FAILED, NETWORK, CANCELLED }

    public static final class SignInPoll {
        private final SignInPollState mState;
        private final String mDetail;

        public SignInPoll(SignInPollState state, String detail) {
            mState = state;
            mDetail = detail != null ? detail : "";
        }

        public SignInPollState getState() {
            return mState;
        }

        /** A safe short reason code or error type. Never a code, token or address. */
        public String getDetail() {
            return mDetail;
        }
    }

    public void checkAuth() {
        updateAuthHeadersIfNeeded();
    }

    private synchronized void updateAuthHeadersIfNeeded() {
        if (mCachedAuthorizationHeader != null && Helpers.equals(mCachedAuthorizationHeader, RetrofitOkHttpHelper.getAuthHeaders().get("Authorization"))
                && System.currentTimeMillis() - mCacheUpdateTime < TOKEN_REFRESH_PERIOD_MS) {
            return;
        }

        updateAuthHeaders();

        mCacheUpdateTime = System.currentTimeMillis();
    }

    private void updateAuthHeaders() {
        // The account can change while its token is on the way. A token is only ever used for the account it was made for.
        for (int attempt = 0; attempt < 3; attempt++) {
            int generation = mAccountManager.getGeneration();
            Account account = mAccountManager.getSelectedAccount();
            String refreshToken = account != null ? ((YouTubeAccount) account).getRefreshToken() : null;
            // get or create authorization on fly
            String header = createAuthorizationHeader(refreshToken);

            synchronized (mAccountManager) {
                boolean current = generation == mAccountManager.getGeneration();
                mCachedAuthorizationHeader = current ? header : null;
                syncWithRetrofit();

                if (current) {
                    break;
                }
            }
        }

        mAccountManager.syncStorage();
    }

    @Override
    public boolean isSigned() {
        // Condition created for the case when a device in offline mode.
        return mAccountManager.getSelectedAccount() != null;
    }

    @Override
    public List<Account> getAccounts() {
        return mAccountManager.getAccounts();
    }

    @Nullable
    @Override
    public Account getSelectedAccount() {
        return mAccountManager.getSelectedAccount();
    }

    public void invalidateCache() {
        mCachedAuthorizationHeader = null;
        mCacheUpdateTime = 0;
    }

    @Override
    public void refreshAccounts() {
        updateAuthHeadersIfNeeded();
        mAccountManager.syncStorage(true);
    }

    // Fix empty content when quickly switch accounts???
    @Override
    public synchronized void selectAccount(Account account) {
        mAccountManager.selectAccount(account);
    }

    @Override
    public synchronized void removeAccount(Account account) {
        mAccountManager.removeAccount(account);
    }

    @Override
    public String printDebugInfo() {
        String name = "none";
        String header = "none";
        String token = "none";

        if (mCachedAuthorizationHeader != null) {
            header = "ok";
        }

        Account account = getSelectedAccount();

        if (account instanceof YouTubeAccount) {
            if (account.getName() != null) {
                name = "ok";
            }
            if (((YouTubeAccount) account).getRefreshToken() != null) {
                token = "ok";
            }
        }

        return String.format("name=%s;header=%s;token=%s", name, header, token);
    }

    /**
     * Authorization should be updated periodically (see expire_in field in response)
     */
    private String createAuthorizationHeader(String refreshToken) {
        Log.d(TAG, "Updating authorization header...");

        String authorizationHeader = null;

        AccessToken token = obtainAccessToken(refreshToken);

        if (token != null) {
            authorizationHeader = String.format("%s %s", token.getTokenType(), token.getAccessToken());
        } else {
            Log.e(TAG, "Access token is null!");
        }

        return authorizationHeader;
    }

    private AccessToken obtainAccessToken(String refreshToken) {
        // We don't have context, so can't create instance here.
        // Let's hope someone already created one for us.
        if (GlobalPreferences.sInstance == null) {
            Log.e(TAG, "GlobalPreferences is null!");
            return null;
        }

        AccessToken token = null;

        if (refreshToken != null) {
            token = getAuthService().updateAccessToken(refreshToken);
        }

        return token;
    }

    private void syncWithRetrofit() {
        if (Helpers.isJUnitTest()) {
            return;
        }

        Map<String, String> headers = RetrofitOkHttpHelper.getAuthHeaders();
        headers.clear();

        Account selectedAccount = getSelectedAccount();

        if (mCachedAuthorizationHeader != null && selectedAccount != null) {
            headers.put("Authorization", mCachedAuthorizationHeader);
            String pageIdToken = ((YouTubeAccount) selectedAccount).getPageIdToken();
            if (pageIdToken != null) {
                // Apply branded account rights (restricted videos). Branded refresh token with current account page id.
                headers.put("X-Goog-Pageid", pageIdToken);
            }
        }
    }

    @Override
    public void addOnAccountChange(OnAccountChange listener) {
        mAccountManager.addOnAccountChange(listener);
    }

    @NonNull
    private static AuthService getAuthService() {
        return AuthService.instance();
    }
}
