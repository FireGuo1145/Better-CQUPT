package httpapi_test

import (
	"bytes"
	"encoding/base64"
	"encoding/json"
	"fmt"
	"net/http"
	"net/http/httptest"
	"net/url"
	"path/filepath"
	"strings"
	"testing"
	"time"

	"bettercqupt-server/internal/config"
	"bettercqupt-server/internal/httpapi"
	"bettercqupt-server/internal/oidc"
	"bettercqupt-server/internal/store"
)

func makeFakeJWT(claims map[string]any) string {
	h := base64.RawURLEncoding.EncodeToString([]byte(`{"alg":"none","typ":"JWT"}`))
	b, _ := json.Marshal(claims)
	p := base64.RawURLEncoding.EncodeToString(b)
	return h + "." + p + ".sig"
}

func TestOIDCLoginBindCurriculumAndTodosFlow(t *testing.T) {
	var mockOIDC *httptest.Server
	var lastNonce string

	mockOIDC = httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		switch r.URL.Path {
		case "/.well-known/openid-configuration":
			_ = json.NewEncoder(w).Encode(map[string]string{
				"issuer":                 mockOIDC.URL,
				"authorization_endpoint": mockOIDC.URL + "/authorize",
				"token_endpoint":         mockOIDC.URL + "/token",
				"userinfo_endpoint":      mockOIDC.URL + "/userinfo",
			})
		case "/token":
			_ = r.ParseForm()
			if r.FormValue("code") != "mock-code-123" {
				http.Error(w, `{"error":"invalid_grant"}`, http.StatusBadRequest)
				return
			}
			idTok := makeFakeJWT(map[string]any{
				"iss":   mockOIDC.URL,
				"sub":   "flweb-sub-001",
				"aud":   "bettercqupt-client",
				"exp":   time.Now().Add(time.Hour).Unix(),
				"nonce": lastNonce,
			})
			_ = json.NewEncoder(w).Encode(map[string]any{
				"access_token": "mock-access-token",
				"token_type":   "Bearer",
				"id_token":     idTok,
			})
		case "/userinfo":
			if r.Header.Get("Authorization") != "Bearer mock-access-token" {
				http.Error(w, "unauthorized", http.StatusUnauthorized)
				return
			}
			_ = json.NewEncoder(w).Encode(map[string]string{
				"sub":                "flweb-sub-001",
				"preferred_username": "fengli_user",
				"email":              "user@flweb.cn",
			})
		default:
			http.NotFound(w, r)
		}
	}))
	defer mockOIDC.Close()

	mockCurriculum := httptest.NewServer(http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		w.Header().Set("Content-Type", "application/json")
		switch r.URL.Path {
		case "/2023000001/curriculum.json":
			_, _ = w.Write([]byte(`{"student_id":"2023000001","week_1_monday":"2026-09-07","instances":[]}`))
		case "/2023000003/curriculum.json":
			_, _ = w.Write([]byte(`{"student_id":"2023000003","week_1_monday":"2026-09-07","instances":[{"week":11,"day":2,"periods":[1,2]}]}`))
		default:
			http.NotFound(w, r)
		}
	}))
	defer mockCurriculum.Close()

	st, err := store.Open(filepath.Join(t.TempDir(), "db.sqlite"))
	if err != nil {
		t.Fatalf("open store: %v", err)
	}
	defer st.Close()

	cfg := config.Config{
		PublicBaseURL:           "https://bettercqupt.flweb.cn",
		OIDCIssuer:              mockOIDC.URL,
		OIDCClientID:            "bettercqupt-client",
		OIDCClientSecret:        "secret",
		OIDCScopes:              []string{"openid", "profile", "email"},
		AdminToken:              "test-admin-secret",
		CurriculumUpstreamBase:  mockCurriculum.URL,
		DefaultAppRedirect:      "bettercqupt://auth/callback",
		AllowedRedirectPrefixes: []string{"bettercqupt://auth/callback", "http://localhost:"},
		SessionTTL:              24 * time.Hour,
	}

	oidcClient := oidc.NewClient(cfg.OIDCIssuer, cfg.OIDCClientID, cfg.OIDCClientSecret, cfg.PublicBaseURL+"/api/auth/oidc/callback", cfg.OIDCScopes)
	api := httpapi.New(cfg, st, oidcClient)
	ts := httptest.NewServer(api.Handler())
	defer ts.Close()

	noRedirect := &http.Client{
		CheckRedirect: func(*http.Request, []*http.Request) error { return http.ErrUseLastResponse },
	}

	// 1. Start OIDC login.
	resp, err := noRedirect.Get(ts.URL + "/api/auth/oidc/login?redirect_uri=" + url.QueryEscape("http://localhost:8123/"))
	if err != nil {
		t.Fatalf("login redirect: %v", err)
	}
	if resp.StatusCode != http.StatusFound {
		t.Fatalf("expected 302, got %d", resp.StatusCode)
	}
	loc, _ := url.Parse(resp.Header.Get("Location"))
	state := loc.Query().Get("state")
	lastNonce = loc.Query().Get("nonce")
	if state == "" || lastNonce == "" {
		t.Fatalf("missing state/nonce in auth redirect: %v", loc)
	}

	// 2. OIDC callback -> redirects to app with ticket.
	cbResp, err := noRedirect.Get(ts.URL + "/api/auth/oidc/callback?code=mock-code-123&state=" + url.QueryEscape(state))
	if err != nil {
		t.Fatalf("callback: %v", err)
	}
	if cbResp.StatusCode != http.StatusFound {
		t.Fatalf("expected 302 callback redirect, got %d", cbResp.StatusCode)
	}
	appLoc, _ := url.Parse(cbResp.Header.Get("Location"))
	ticket := appLoc.Query().Get("ticket")
	if ticket == "" {
		t.Fatalf("expected ticket in redirect, got %v", appLoc)
	}

	// 3. Exchange ticket -> get Bearer token & unbound new user.
	exResp, err := http.Post(ts.URL+"/api/auth/exchange", "application/json", strings.NewReader(`{"ticket":"`+ticket+`"}`))
	if err != nil {
		t.Fatalf("exchange: %v", err)
	}
	var exData struct {
		Token string `json:"token"`
		User  struct {
			Username string `json:"username"`
			Bound    bool   `json:"bound"`
		} `json:"user"`
	}
	_ = json.NewDecoder(exResp.Body).Decode(&exData)
	if exData.Token == "" || exData.User.Bound || exData.User.Username != "fengli_user" {
		t.Fatalf("unexpected exchange response: %+v", exData)
	}

	// 4. Bind studentNo + unifyId.
	bindReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/user/bind", bytes.NewBufferString(`{"studentNo":"2023000001","unifyId":"1234567"}`))
	bindReq.Header.Set("Authorization", "Bearer "+exData.Token)
	bindReq.Header.Set("Content-Type", "application/json")
	bindResp, err := http.DefaultClient.Do(bindReq)
	if err != nil || bindResp.StatusCode != http.StatusOK {
		t.Fatalf("bind failed: %v status=%v", err, bindResp)
	}

	// 5. Fetch curriculum through Better CQUPT server.
	curReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/curriculum", nil)
	curReq.Header.Set("Authorization", "Bearer "+exData.Token)
	curResp, err := http.DefaultClient.Do(curReq)
	if err != nil || curResp.StatusCode != http.StatusOK {
		t.Fatalf("curriculum failed: %v status=%v", err, curResp)
	}

	// 6. Create, list, and delete todo.
	todoReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/todos", bytes.NewBufferString(
		`{"week":11,"day":2,"periods":[3,4],"date":"2026-11-17","startTime":"10:15","endTime":"11:55","title":"自习","note":"老图"}`,
	))
	todoReq.Header.Set("Authorization", "Bearer "+exData.Token)
	todoReq.Header.Set("Content-Type", "application/json")
	todoResp, err := http.DefaultClient.Do(todoReq)
	if err != nil || todoResp.StatusCode != http.StatusCreated {
		t.Fatalf("create todo failed: %v status=%v", err, todoResp)
	}
	var created struct {
		Todo struct {
			ID string `json:"id"`
		} `json:"todo"`
	}
	_ = json.NewDecoder(todoResp.Body).Decode(&created)
	if created.Todo.ID == "" {
		t.Fatalf("expected todo id")
	}

	delReq, _ := http.NewRequest(http.MethodDelete, ts.URL+"/api/todos/"+created.Todo.ID, nil)
	delReq.Header.Set("Authorization", "Bearer "+exData.Token)
	delResp, err := http.DefaultClient.Do(delReq)
	if err != nil || delResp.StatusCode != http.StatusOK {
		t.Fatalf("delete todo failed: %v status=%v", err, delResp)
	}

	// 7. Create a second user directly in SQLite and test:
	//    - unique binding conflict (409)
	//    - username rename
	//    - friend request -> accept -> message -> 200-char limit -> 10/min rate limit
	//    - admin overview + ban
	u2, _, err := st.UpsertOIDCUser("flweb-sub-002", "bob", "bob@flweb.cn")
	if err != nil {
		t.Fatalf("upsert u2: %v", err)
	}
	tok2, _, err := st.CreateSession(u2.ID, time.Hour)
	if err != nil {
		t.Fatalf("session u2: %v", err)
	}

	// Duplicate studentNo must be rejected with 409.
	dupBind, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/user/bind", strings.NewReader(`{"studentNo":"2023000001","unifyId":"7654321"}`))
	dupBind.Header.Set("Authorization", "Bearer "+tok2)
	dupBind.Header.Set("Content-Type", "application/json")
	dupResp, _ := http.DefaultClient.Do(dupBind)
	if dupResp.StatusCode != http.StatusConflict {
		t.Fatalf("expected 409 for duplicate studentNo, got %d", dupResp.StatusCode)
	}

	// Valid unique bind for u2.
	okBind, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/user/bind", strings.NewReader(`{"studentNo":"2023000002","unifyId":"7654321"}`))
	okBind.Header.Set("Authorization", "Bearer "+tok2)
	okBind.Header.Set("Content-Type", "application/json")
	okBindResp, _ := http.DefaultClient.Do(okBind)
	if okBindResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for u2 bind, got %d", okBindResp.StatusCode)
	}

	// Rename username for u2.
	renReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/user/profile", strings.NewReader(`{"username":"重邮小王"}`))
	renReq.Header.Set("Authorization", "Bearer "+tok2)
	renReq.Header.Set("Content-Type", "application/json")
	renResp, _ := http.DefaultClient.Do(renReq)
	if renResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for rename, got %d", renResp.StatusCode)
	}

	// Friend request from u1 to u2 using unifyId.
	frReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/friends/request", strings.NewReader(`{"query":"7654321","note":"你好"}`))
	frReq.Header.Set("Authorization", "Bearer "+exData.Token)
	frReq.Header.Set("Content-Type", "application/json")
	frResp, _ := http.DefaultClient.Do(frReq)
	if frResp.StatusCode != http.StatusCreated {
		t.Fatalf("expected 201 for friend request, got %d", frResp.StatusCode)
	}
	var frBody struct {
		Request struct {
			ID string `json:"id"`
		} `json:"request"`
	}
	_ = json.NewDecoder(frResp.Body).Decode(&frBody)

	// u2 accepts.
	accReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/friends/requests/"+frBody.Request.ID+"/respond", strings.NewReader(`{"accept":true}`))
	accReq.Header.Set("Authorization", "Bearer "+tok2)
	accReq.Header.Set("Content-Type", "application/json")
	accResp, _ := http.DefaultClient.Do(accReq)
	if accResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for accept, got %d", accResp.StatusCode)
	}

	// > 200 runes message rejected with 400.
	longMsg := strings.Repeat("你", 201)
	longReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u2.ID+`","content":"`+longMsg+`"}`))
	longReq.Header.Set("Authorization", "Bearer "+exData.Token)
	longReq.Header.Set("Content-Type", "application/json")
	longResp, _ := http.DefaultClient.Do(longReq)
	if longResp.StatusCode != http.StatusBadRequest {
		t.Fatalf("expected 400 for >200 runes, got %d", longResp.StatusCode)
	}

	// Send 10 messages (ok), 11th must hit 429 rate limit.
	for i := 0; i < 10; i++ {
		mReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u2.ID+`","content":"hello"}`))
		mReq.Header.Set("Authorization", "Bearer "+exData.Token)
		mReq.Header.Set("Content-Type", "application/json")
		mResp, _ := http.DefaultClient.Do(mReq)
		if mResp.StatusCode != http.StatusCreated {
			t.Fatalf("msg %d expected 201, got %d", i+1, mResp.StatusCode)
		}
	}
	m11, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u2.ID+`","content":"too fast"}`))
	m11.Header.Set("Authorization", "Bearer "+exData.Token)
	m11.Header.Set("Content-Type", "application/json")
	m11Resp, _ := http.DefaultClient.Do(m11)
	if m11Resp.StatusCode != http.StatusTooManyRequests {
		t.Fatalf("expected 429 on 11th message, got %d", m11Resp.StatusCode)
	}

	// Admin overview + ban u2.
	admReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/admin/overview", nil)
	admReq.Header.Set("Authorization", "Bearer test-admin-secret")
	admResp, _ := http.DefaultClient.Do(admReq)
	if admResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for admin overview, got %d", admResp.StatusCode)
	}

	banReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/admin/users/"+u2.ID+"/ban", strings.NewReader(`{"banned":true,"reason":"test"}`))
	banReq.Header.Set("Authorization", "Bearer test-admin-secret")
	banReq.Header.Set("Content-Type", "application/json")
	banResp, _ := http.DefaultClient.Do(banReq)
	if banResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for ban, got %d", banResp.StatusCode)
	}

	// Banned u2 session must be rejected.
	me2, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/user/me", nil)
	me2.Header.Set("Authorization", "Bearer "+tok2)
	me2Resp, _ := http.DefaultClient.Do(me2)
	if me2Resp.StatusCode != http.StatusUnauthorized && me2Resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 401/403 for banned user, got %d", me2Resp.StatusCode)
	}

	// Admin broadcast from built-in "系统提醒" (id="1") reaches active u1 (and skips banned u2).
	bcReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/admin/broadcast", strings.NewReader(`{"content":"系统维护通知"}`))
	bcReq.Header.Set("Authorization", "Bearer test-admin-secret")
	bcReq.Header.Set("Content-Type", "application/json")
	bcResp, _ := http.DefaultClient.Do(bcReq)
	if bcResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for broadcast, got %d", bcResp.StatusCode)
	}
	var bcBody struct {
		Sent int `json:"sent"`
	}
	_ = json.NewDecoder(bcResp.Body).Decode(&bcBody)
	if bcBody.Sent != 1 {
		t.Fatalf("expected broadcast sent=1 (u1 only, u2 banned), got %d", bcBody.Sent)
	}

	// u1 can read messages from "系统提醒" (id="1").
	sysMsgReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/messages?peerId=1", nil)
	sysMsgReq.Header.Set("Authorization", "Bearer "+exData.Token)
	sysMsgResp, _ := http.DefaultClient.Do(sysMsgReq)
	if sysMsgResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 reading system messages, got %d", sysMsgResp.StatusCode)
	}

	// 8. Test "没课约" free peers + temporary 1-message-before-reply + blocking.
	u3, _, _ := st.UpsertOIDCUser("flweb-sub-003", "charlie", "c@flweb.cn")
	_, _ = st.BindSchoolAccount(u3.ID, "2023000003", "3333333")
	tok3, _, _ := st.CreateSession(u3.ID, time.Hour)

	// At week=11, day=2, period=3 -> u3 has no class (only periods 1,2) so u3 is free!
	fpReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/free-peers?week=11&day=2&period=3", nil)
	fpReq.Header.Set("Authorization", "Bearer "+exData.Token)
	fpResp, _ := http.DefaultClient.Do(fpReq)
	if fpResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for free-peers, got %d", fpResp.StatusCode)
	}
	var fpBody struct {
		Peers []struct {
			UserID string `json:"userId"`
		} `json:"peers"`
	}
	_ = json.NewDecoder(fpResp.Body).Decode(&fpBody)
	if len(fpBody.Peers) != 1 || fpBody.Peers[0].UserID != u3.ID {
		t.Fatalf("expected u3 free at period 3, got %+v", fpBody.Peers)
	}

	// Temporary message: u3 sends 1 message to u1 (ok), 2nd message before u1 replies -> 403.
	tm1, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u2.ID+`","content":"hi"}`))
	// Send from u3 to u1 (u1's id from store).
	u1, _ := st.FindUserBySchoolQuery("2023000001")
	tm1, _ = http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u1.ID+`","content":"约自习吗"}`))
	tm1.Header.Set("Authorization", "Bearer "+tok3)
	tm1.Header.Set("Content-Type", "application/json")
	tm1Resp, _ := http.DefaultClient.Do(tm1)
	if tm1Resp.StatusCode != http.StatusCreated {
		t.Fatalf("expected 201 for 1st temp msg, got %d", tm1Resp.StatusCode)
	}
	tm2, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/messages", strings.NewReader(`{"toUserId":"`+u1.ID+`","content":"第二条"}`))
	tm2.Header.Set("Authorization", "Bearer "+tok3)
	tm2.Header.Set("Content-Type", "application/json")
	tm2Resp, _ := http.DefaultClient.Do(tm2)
	if tm2Resp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for 2nd temp msg before reply, got %d", tm2Resp.StatusCode)
	}

	// u1 blocks u3 -> u3 no longer appears in free-peers.
	blkReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/blocks", strings.NewReader(`{"userId":"`+u3.ID+`"}`))
	blkReq.Header.Set("Authorization", "Bearer "+exData.Token)
	blkReq.Header.Set("Content-Type", "application/json")
	blkResp, _ := http.DefaultClient.Do(blkReq)
	if blkResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 for block, got %d", blkResp.StatusCode)
	}
	fpReq2, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/free-peers?week=11&day=2&period=3", nil)
	fpReq2.Header.Set("Authorization", "Bearer "+exData.Token)
	fpResp2, _ := http.DefaultClient.Do(fpReq2)
	var fpBody2 struct {
		Peers []struct {
			UserID string `json:"userId"`
		} `json:"peers"`
	}
	_ = json.NewDecoder(fpResp2.Body).Decode(&fpBody2)
	if len(fpBody2.Peers) != 0 {
		t.Fatalf("expected 0 free peers after block, got %+v", fpBody2.Peers)
	}

	// 9. All-members group chat + owner (1706868) + sensitive word star masking.
	ownerUser, _, err := st.UpsertOIDCUser("sub-owner-1706868", "群主大大", "owner@example.com")
	if err != nil {
		t.Fatalf("create owner user: %v", err)
	}
	if _, err := st.BindSchoolAccount(ownerUser.ID, "2023219999", "1706868"); err != nil {
		t.Fatalf("bind owner unify_id: %v", err)
	}
	ownerTok, _, err := st.CreateSession(ownerUser.ID, time.Hour)
	if err != nil {
		t.Fatalf("create owner session: %v", err)
	}

	gListReq, _ := http.NewRequest(http.MethodGet, ts.URL+"/api/groups", nil)
	gListReq.Header.Set("Authorization", "Bearer "+tok3)
	gListResp, _ := http.DefaultClient.Do(gListReq)
	if gListResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 listing groups, got %d", gListResp.StatusCode)
	}
	var gListBody struct {
		Groups []store.GroupInfo `json:"groups"`
	}
	_ = json.NewDecoder(gListResp.Body).Decode(&gListBody)
	if len(gListBody.Groups) != 1 || gListBody.Groups[0].ID != store.AllGroupID || gListBody.Groups[0].OwnerUnifyID != "1706868" {
		t.Fatalf("unexpected group info: %+v", gListBody.Groups)
	}

	gSendReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/messages", strings.NewReader(`{"content":"大家好，别骂傻逼"}`))
	gSendReq.Header.Set("Authorization", "Bearer "+tok3)
	gSendReq.Header.Set("Content-Type", "application/json")
	gSendResp, _ := http.DefaultClient.Do(gSendReq)
	if gSendResp.StatusCode != http.StatusCreated {
		t.Fatalf("expected 201 sending group msg, got %d", gSendResp.StatusCode)
	}
	var gSendBody struct {
		Message store.GroupMessage `json:"message"`
	}
	_ = json.NewDecoder(gSendResp.Body).Decode(&gSendBody)
	if gSendBody.Message.Content != "大家好，别骂**" {
		t.Fatalf("expected sensitive word masked with stars, got %q", gSendBody.Message.Content)
	}

	// Non-owner cannot delete u3's message.
	delDenied, _ := http.NewRequest(http.MethodDelete, fmt.Sprintf("%s/api/groups/all/messages/%d", ts.URL, gSendBody.Message.ID), nil)
	delDenied.Header.Set("Authorization", "Bearer "+exData.Token)
	delDeniedResp, _ := http.DefaultClient.Do(delDenied)
	if delDeniedResp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 when non-owner deletes another user's group msg, got %d", delDeniedResp.StatusCode)
	}

	// Group owner (1706868) can delete any message.
	delAllowed, _ := http.NewRequest(http.MethodDelete, fmt.Sprintf("%s/api/groups/all/messages/%d", ts.URL, gSendBody.Message.ID), nil)
	delAllowed.Header.Set("Authorization", "Bearer "+ownerTok)
	delAllowedResp, _ := http.DefaultClient.Do(delAllowed)
	if delAllowedResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 when group owner deletes group msg, got %d", delAllowedResp.StatusCode)
	}

	// All-members group cannot be left.
	leaveReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/leave", nil)
	leaveReq.Header.Set("Authorization", "Bearer "+tok3)
	leaveResp, _ := http.DefaultClient.Do(leaveReq)
	if leaveResp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 leaving all-members group, got %d", leaveResp.StatusCode)
	}

	// Owner promotes u4 to admin; non-owner cannot promote.
	u4, _, err := st.UpsertOIDCUser("sub-admin-4", "小管理员", "adm4@example.com")
	if err != nil {
		t.Fatalf("create u4: %v", err)
	}
	tok4, _, err := st.CreateSession(u4.ID, time.Hour)
	if err != nil {
		t.Fatalf("create tok4: %v", err)
	}

	admDenied, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/admins", strings.NewReader(`{"userId":"`+u3.ID+`","isAdmin":true}`))
	admDenied.Header.Set("Authorization", "Bearer "+exData.Token)
	admDenied.Header.Set("Content-Type", "application/json")
	admDeniedResp, _ := http.DefaultClient.Do(admDenied)
	if admDeniedResp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 when non-owner sets admin, got %d", admDeniedResp.StatusCode)
	}

	admOk, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/admins", strings.NewReader(`{"userId":"`+u4.ID+`","isAdmin":true}`))
	admOk.Header.Set("Authorization", "Bearer "+ownerTok)
	admOk.Header.Set("Content-Type", "application/json")
	admOkResp, _ := http.DefaultClient.Do(admOk)
	if admOkResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 when owner promotes admin, got %d", admOkResp.StatusCode)
	}

	// Admin (u4) turns on all-mute -> regular member u3 blocked (403), admin u4 allowed (201).
	muteReq, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/mute", strings.NewReader(`{"allMuted":true}`))
	muteReq.Header.Set("Authorization", "Bearer "+tok4)
	muteReq.Header.Set("Content-Type", "application/json")
	muteResp, _ := http.DefaultClient.Do(muteReq)
	if muteResp.StatusCode != http.StatusOK {
		t.Fatalf("expected 200 when admin toggles all-mute, got %d", muteResp.StatusCode)
	}

	mutedSend, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/messages", strings.NewReader(`{"content":"被禁言测试"}`))
	mutedSend.Header.Set("Authorization", "Bearer "+tok3)
	mutedSend.Header.Set("Content-Type", "application/json")
	mutedSendResp, _ := http.DefaultClient.Do(mutedSend)
	if mutedSendResp.StatusCode != http.StatusForbidden {
		t.Fatalf("expected 403 for member sending while all-muted, got %d", mutedSendResp.StatusCode)
	}

	adminSend, _ := http.NewRequest(http.MethodPost, ts.URL+"/api/groups/all/messages", strings.NewReader(`{"content":"管理员公告"}`))
	adminSend.Header.Set("Authorization", "Bearer "+tok4)
	adminSend.Header.Set("Content-Type", "application/json")
	adminSendResp, _ := http.DefaultClient.Do(adminSend)
	if adminSendResp.StatusCode != http.StatusCreated {
		t.Fatalf("expected 201 for admin sending while all-muted, got %d", adminSendResp.StatusCode)
	}
}
