package com.liskovsoft.youtubeapi.auth.V2;

import androidx.annotation.Nullable;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.liskovsoft.sharedutils.mylogger.Log;
import com.liskovsoft.youtubeapi.app.AppService;
import com.liskovsoft.googlecommon.common.models.auth.AccessToken;
import com.liskovsoft.googlecommon.common.models.auth.UserCode;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountInt;
import com.liskovsoft.googlecommon.common.models.auth.info.AccountsList;
import com.liskovsoft.googlecommon.common.helpers.RetrofitHelper;
import okhttp3.ResponseBody;
import retrofit2.Call;
import retrofit2.Response;

import java.io.IOException;
import java.util.List;
import java.util.Locale;

public class AuthService {
    private static final String TAG = AuthService.class.getSimpleName();
    private static AuthService sInstance;
    private final AuthApi mAuthApi;
    private static final int REFRESH_TOKEN_ATTEMPTS = 200;
    private static final long REFRESH_TOKEN_ATTEMPT_INTERVAL_MS = 5_000;
    /** Added to the interval when YouTube asks us to slow down (or keeps failing). */
    private static final long SLOW_DOWN_EXTRA_MS = 5_000;
    private static final long MAX_INTERVAL_MS = 15_000;
    private final AppService mAppService;

    private AuthService() {
        mAuthApi = RetrofitHelper.create(AuthApi.class);
        mAppService = AppService.instance();
    }

    public static AuthService instance() {
        if (sInstance == null) {
            sInstance = new AuthService();
        }

        return sInstance;
    }

    /**
     * Returns user code that user should apply on the page<br/>
     * <a href=https://youtube.com/activate>https://youtube.com/activate</a>
     * @return response with user code and device code
     */
    public UserCode getUserCode() {
        Call<UserCode> wrapper = mAuthApi.getUserCode(
                AuthApiHelper.getUserCodeQuery(mAppService.getClientId())
        );
        return RetrofitHelper.get(wrapper);
    }

    /**
     * Note, before calling this method user should apply the 'user code' on the page<br/>
     * <a href=https://youtube.com/activate>https://youtube.com/activate</a>
     * @param deviceCode the code contained inside the response of the method {@link #getUserCode()}
     * @return refresh token that should be stored inside the app registry for future use
     */
    public AccessToken getAccessToken(String deviceCode) {
        AccessTokenPoll poll = pollAccessToken(deviceCode);
        return poll.getState() == AccessTokenPoll.State.APPROVED ? poll.getToken() : null;
    }

    /**
     * One poll of the device sign-in. Network and OAuth errors come back as a state instead of
     * an exception, and nothing here logs the device code, client details or response bodies.
     */
    public AccessTokenPoll pollAccessToken(String deviceCode) {
        Call<AccessToken> wrapper = mAuthApi.getAccessToken(
                AuthApiHelper.getRefreshTokenQuery(deviceCode, mAppService.getClientId(), mAppService.getClientSecret()));
        Response<AccessToken> response;
        try {
            response = wrapper.execute();
        } catch (IOException | RuntimeException e) {
            return new AccessTokenPoll(AccessTokenPoll.State.NETWORK, null, e.getClass().getSimpleName());
        }
        if (response == null) {
            return new AccessTokenPoll(AccessTokenPoll.State.NETWORK, null, "NoResponse");
        }
        if (response.isSuccessful()) {
            AccessToken token = response.body();
            if (token != null && token.getRefreshToken() != null) {
                return new AccessTokenPoll(AccessTokenPoll.State.APPROVED, token, "");
            }
            String error = token != null ? token.getError() : null;
            return classifyPollError(error != null ? error : "no_refresh_token", response.code());
        }
        return classifyPollError(readErrorCode(response.errorBody()), response.code());
    }

    private static AccessTokenPoll classifyPollError(String error, int httpCode) {
        String e = error == null ? "" : error.trim().toLowerCase(Locale.US);
        if ("slow_down".equals(e)) return new AccessTokenPoll(AccessTokenPoll.State.SLOW_DOWN, null, e);
        if ("access_denied".equals(e)) return new AccessTokenPoll(AccessTokenPoll.State.DENIED, null, e);
        if ("expired_token".equals(e)) return new AccessTokenPoll(AccessTokenPoll.State.EXPIRED, null, e);
        if ("authorization_pending".equals(e)) return new AccessTokenPoll(AccessTokenPoll.State.WAITING, null, e);
        if (httpCode >= 500 || httpCode == 408 || httpCode == 429) {
            return new AccessTokenPoll(AccessTokenPoll.State.NETWORK, null, "http_" + httpCode);
        }
        if (e.isEmpty()) {
            if (httpCode == 403) return new AccessTokenPoll(AccessTokenPoll.State.NETWORK, null, "http_403");
            if (httpCode == 400 || httpCode == 428 || httpCode == 200) {
                return new AccessTokenPoll(AccessTokenPoll.State.WAITING, null, "");
            }
        }
        String safe = e.matches("[a-z0-9_.-]{1,60}") ? e : "http_" + httpCode;
        return new AccessTokenPoll(AccessTokenPoll.State.FAILED, null, safe);
    }

    @Nullable
    private static String readErrorCode(@Nullable ResponseBody body) {
        if (body == null) return null;
        try (ResponseBody b = body) {
            String text = b.string();
            JsonElement root = JsonParser.parseString(text);
            if (root != null && root.isJsonObject()) {
                JsonObject obj = root.getAsJsonObject();
                JsonElement error = obj.get("error");
                if (error != null && error.isJsonPrimitive()) return error.getAsString();
            }
        } catch (Exception ignored) {
            return null;
        }
        return null;
    }

    public static final class AccessTokenPoll {
        public enum State { WAITING, SLOW_DOWN, APPROVED, DENIED, EXPIRED, FAILED, NETWORK }

        private final State mState;
        private final AccessToken mToken;
        private final String mDetail;

        public AccessTokenPoll(State state, @Nullable AccessToken token, String detail) {
            mState = state;
            mToken = token;
            mDetail = detail != null ? detail : "";
        }

        public State getState() {
            return mState;
        }

        @Nullable
        public AccessToken getToken() {
            return mToken;
        }

        public String getDetail() {
            return mDetail;
        }
    }

    /**
     * Returns temporal access token that should be refreshed after some period of time
     * @param refreshToken token obtained from previous method
     * @return temporal access token
     */
    public AccessToken updateAccessToken(String refreshToken) {
        Call<AccessToken> wrapper = mAuthApi.updateAccessToken(
                AuthApiHelper.getAccessTokenQuery(refreshToken,
                        mAppService.getClientId(),
                        mAppService.getClientSecret())
        );
        return RetrofitHelper.getWithErrors(wrapper);
    }

    public AccessToken updateAccessTokenRaw(String rawJsonAuthData) {
        Call<AccessToken> wrapper = mAuthApi.updateAccessToken(rawJsonAuthData);
        return RetrofitHelper.get(wrapper);
    }

    public AccessToken getAccessTokenWait(String deviceCode) throws InterruptedException {
        return getAccessTokenWait(deviceCode, 0, null);
    }

    /**
     * Polls until the code is approved. Uses the interval YouTube returned with the code (never
     * faster than 5 s), backs off when YouTube says {@code slow_down} or keeps failing, and stops
     * as soon as the caller is no longer interested (Cancel).
     *
     * @return the token, or {@code null} when the caller cancelled
     */
    public AccessToken getAccessTokenWait(String deviceCode, int intervalSeconds,
                                          java.util.function.BooleanSupplier isCancelled) throws InterruptedException {
        AccessTokenPoll poll = null;
        long intervalMs = Math.max(intervalSeconds, 5) * 1_000L;
        int consecutiveFailures = 0;

        for (int i = 0; i < REFRESH_TOKEN_ATTEMPTS; i++) {
            if (isCancelled != null && isCancelled.getAsBoolean()) {
                return null;
            }

            Thread.sleep(intervalMs);

            if (isCancelled != null && isCancelled.getAsBoolean()) {
                return null;
            }

            poll = pollAccessToken(deviceCode);

            switch (poll.getState()) {
                case APPROVED:
                    return poll.getToken();
                case WAITING:
                    consecutiveFailures = 0;
                    break;
                case SLOW_DOWN:
                    intervalMs = Math.min(intervalMs + SLOW_DOWN_EXTRA_MS, MAX_INTERVAL_MS);
                    break;
                case NETWORK:
                    // A network problem usually means the connection is down, so keep trying patiently.
                    consecutiveFailures++;
                    if (consecutiveFailures >= 3) {
                        intervalMs = Math.min(intervalMs + SLOW_DOWN_EXTRA_MS, MAX_INTERVAL_MS);
                        consecutiveFailures = 0;
                    }
                    break;
                case DENIED:
                case EXPIRED:
                case FAILED:
                default:
                    Log.e(TAG, "Sign-in did not finish (" + poll.getState().name().toLowerCase(Locale.US) + ")");
                    return null;
            }
        }

        Log.e(TAG, "Sign-in did not finish before the code ran out");
        return null;
    }

    /**
     * NOTE: Requires the auth header to be set before the call
     */
    @Nullable
    public List<AccountInt> getAccounts() {
        Call<AccountsList> wrapper = mAuthApi.getAccountsList(AuthApiHelper.getAccountsListQuery());

        AccountsList accountsList = RetrofitHelper.get(wrapper);

        return accountsList != null ? accountsList.getAccounts() : null;
    }
}
