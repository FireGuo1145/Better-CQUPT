package httpapi

import (
	"context"
	"crypto/subtle"
	"encoding/json"
	"errors"
	"fmt"
	"html"
	"io"
	"net/http"
	"net/url"
	"regexp"
	"strconv"
	"strings"
	"sync"
	"time"
	"unicode/utf8"

	"bettercqupt-server/internal/censor"
	"bettercqupt-server/internal/config"
	"bettercqupt-server/internal/oidc"
	"bettercqupt-server/internal/store"
)

var (
	reStudentNo = regexp.MustCompile(`^\d{10}$`)
	reUnifyID   = regexp.MustCompile(`^\d{7}$`)
)

const (
	MaxMessageRunes = 200
	RateLimitMax    = 10
	RateLimitWindow = time.Minute
)

type authState struct {
	Nonce        string
	CodeVerifier string
	AppRedirect  string
	ExpiresAt    time.Time
}

type authTicket struct {
	UserID    string
	ExpiresAt time.Time
}

type curriculumCacheEntry struct {
	Body      []byte
	ExpiresAt time.Time
}

type Server struct {
	cfg        config.Config
	store      *store.Store
	oidcClient *oidc.Client
	httpClient *http.Client

	mu        sync.Mutex
	states    map[string]authState
	tickets   map[string]authTicket
	curCache  map[string]curriculumCacheEntry
	msgWindow map[string][]time.Time
}

func New(cfg config.Config, st *store.Store, oidcClient *oidc.Client) *Server {
	return &Server{
		cfg:        cfg,
		store:      st,
		oidcClient: oidcClient,
		httpClient: &http.Client{Timeout: 15 * time.Second},
		states:     make(map[string]authState),
		tickets:    make(map[string]authTicket),
		curCache:   make(map[string]curriculumCacheEntry),
		msgWindow:  make(map[string][]time.Time),
	}
}

func (s *Server) Handler() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("GET /healthz", s.handleHealth)

	// OIDC & Session
	mux.HandleFunc("GET /api/auth/oidc/login", s.handleOIDCLogin)
	mux.HandleFunc("GET /api/auth/oidc/callback", s.handleOIDCCallback)
	mux.HandleFunc("POST /api/auth/exchange", s.handleExchange)
	mux.HandleFunc("POST /api/auth/logout", s.handleLogout)

	// User profile & binding
	mux.HandleFunc("GET /api/user/me", s.handleMe)
	mux.HandleFunc("POST /api/user/bind", s.handleBind)
	mux.HandleFunc("POST /api/user/profile", s.handleUpdateProfile)

	// Curriculum & Todos
	mux.HandleFunc("GET /api/curriculum", s.handleCurriculum)
	mux.HandleFunc("GET /api/todos", s.handleListTodos)
	mux.HandleFunc("POST /api/todos", s.handleCreateTodo)
	mux.HandleFunc("DELETE /api/todos/{id}", s.handleDeleteTodo)

	// Friends, Blocks, Free-Peers & Messages
	mux.HandleFunc("GET /api/friends", s.handleListFriends)
	mux.HandleFunc("POST /api/friends/request", s.handleFriendRequest)
	mux.HandleFunc("POST /api/friends/requests/{id}/respond", s.handleRespondFriendRequest)
	mux.HandleFunc("DELETE /api/friends/{userId}", s.handleRemoveFriend)
	mux.HandleFunc("POST /api/blocks", s.handleBlockUser)
	mux.HandleFunc("DELETE /api/blocks/{userId}", s.handleUnblockUser)
	mux.HandleFunc("GET /api/free-peers", s.handleFreePeers)
	mux.HandleFunc("GET /api/messages", s.handleListMessages)
	mux.HandleFunc("POST /api/messages", s.handleSendMessage)
	mux.HandleFunc("GET /api/groups", s.handleListGroups)
	mux.HandleFunc("GET /api/groups/{id}/messages", s.handleListGroupMessages)
	mux.HandleFunc("POST /api/groups/{id}/messages", s.handleSendGroupMessage)
	mux.HandleFunc("DELETE /api/groups/{id}/messages/{msgId}", s.handleDeleteGroupMessage)
	mux.HandleFunc("GET /api/groups/{id}/members", s.handleListGroupMembers)
	mux.HandleFunc("POST /api/groups/{id}/admins", s.handleSetGroupAdmin)
	mux.HandleFunc("POST /api/groups/{id}/mute", s.handleSetGroupMute)
	mux.HandleFunc("POST /api/groups/{id}/leave", s.handleLeaveGroup)

	// Admin panel & API
	mux.HandleFunc("GET /admin", s.handleAdminPage)
	mux.HandleFunc("GET /api/admin/overview", s.handleAdminOverview)
	mux.HandleFunc("POST /api/admin/broadcast", s.handleAdminBroadcast)
	mux.HandleFunc("PUT /api/admin/users/{id}", s.handleAdminUpdateUser)
	mux.HandleFunc("POST /api/admin/users/{id}/ban", s.handleAdminBanUser)
	mux.HandleFunc("DELETE /api/admin/users/{id}", s.handleAdminDeleteUser)
	mux.HandleFunc("DELETE /api/admin/messages/{id}", s.handleAdminDeleteMessage)

	return s.withCORS(mux)
}

func (s *Server) withCORS(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		origin := r.Header.Get("Origin")
		if origin != "" {
			w.Header().Set("Access-Control-Allow-Origin", origin)
			w.Header().Set("Vary", "Origin")
		} else {
			w.Header().Set("Access-Control-Allow-Origin", "*")
		}
		w.Header().Set("Access-Control-Allow-Headers", "Authorization, Content-Type, Accept")
		w.Header().Set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS")
		if r.Method == http.MethodOptions {
			w.WriteHeader(http.StatusNoContent)
			return
		}
		next.ServeHTTP(w, r)
	})
}

type userDTO struct {
	ID        string `json:"id"`
	Username  string `json:"username"`
	Email     string `json:"email"`
	StudentNo string `json:"studentNo"`
	UnifyID   string `json:"unifyId"`
	Bound     bool   `json:"bound"`
	Banned    bool   `json:"banned"`
	BanReason string `json:"banReason,omitempty"`
}

func toUserDTO(u store.User) userDTO {
	return userDTO{
		ID:        u.ID,
		Username:  u.Username,
		Email:     u.Email,
		StudentNo: u.StudentNo,
		UnifyID:   u.UnifyID,
		Bound:     u.Bound(),
		Banned:    u.Banned,
		BanReason: u.BanReason,
	}
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}

func writeError(w http.ResponseWriter, status int, msg string) {
	writeJSON(w, status, map[string]string{"error": msg})
}

func bearerToken(r *http.Request) string {
	auth := strings.TrimSpace(r.Header.Get("Authorization"))
	if len(auth) < 7 || !strings.EqualFold(auth[:7], "Bearer ") {
		return ""
	}
	return strings.TrimSpace(auth[7:])
}

func banMessage(u store.User) string {
	if u.BanReason != "" {
		return "账号已被封禁：" + u.BanReason
	}
	return "账号已被封禁"
}

func (s *Server) requireUser(w http.ResponseWriter, r *http.Request) (store.User, bool) {
	tok := bearerToken(r)
	u, err := s.store.GetUserByToken(tok)
	if err != nil {
		writeError(w, http.StatusUnauthorized, "登录已失效，请重新使用风梨通行证登录")
		return store.User{}, false
	}
	if u.Banned {
		writeError(w, http.StatusForbidden, banMessage(u))
		return store.User{}, false
	}
	return u, true
}

func (s *Server) requireAdmin(w http.ResponseWriter, r *http.Request) bool {
	if s.cfg.AdminToken == "" {
		writeError(w, http.StatusServiceUnavailable, "服务端未配置 ADMIN_TOKEN，管理后台已禁用")
		return false
	}
	got := bearerToken(r)
	if len(got) != len(s.cfg.AdminToken) || subtle.ConstantTimeCompare([]byte(got), []byte(s.cfg.AdminToken)) != 1 {
		writeError(w, http.StatusUnauthorized, "管理员令牌无效")
		return false
	}
	return true
}

func (s *Server) checkMessageRateLimit(userID string) bool {
	now := time.Now()
	cutoff := now.Add(-RateLimitWindow)
	s.mu.Lock()
	defer s.mu.Unlock()
	prev := s.msgWindow[userID]
	kept := prev[:0]
	for _, ts := range prev {
		if ts.After(cutoff) {
			kept = append(kept, ts)
		}
	}
	if len(kept) >= RateLimitMax {
		s.msgWindow[userID] = kept
		return false
	}
	s.msgWindow[userID] = append(kept, now)
	return true
}

func (s *Server) handleHealth(w http.ResponseWriter, _ *http.Request) {
	writeJSON(w, http.StatusOK, map[string]any{
		"ok":     true,
		"issuer": s.cfg.OIDCIssuer,
	})
}

func (s *Server) allowedRedirect(raw string) string {
	raw = strings.TrimSpace(raw)
	if raw == "" {
		return s.cfg.DefaultAppRedirect
	}
	for _, prefix := range s.cfg.AllowedRedirectPrefixes {
		if strings.HasPrefix(raw, prefix) {
			return raw
		}
	}
	return s.cfg.DefaultAppRedirect
}

func (s *Server) handleOIDCLogin(w http.ResponseWriter, r *http.Request) {
	appRedirect := s.allowedRedirect(r.URL.Query().Get("redirect_uri"))
	state := store.RandomHex(16)
	nonce := store.RandomHex(16)
	verifier, challenge := oidc.GeneratePKCE()

	authURL, err := s.oidcClient.BuildAuthURL(r.Context(), state, nonce, challenge)
	if err != nil {
		writeError(w, http.StatusServiceUnavailable, "风梨通行证 OIDC 服务暂不可用："+err.Error())
		return
	}

	now := time.Now()
	s.mu.Lock()
	for k, v := range s.states {
		if now.After(v.ExpiresAt) {
			delete(s.states, k)
		}
	}
	s.states[state] = authState{
		Nonce:        nonce,
		CodeVerifier: verifier,
		AppRedirect:  appRedirect,
		ExpiresAt:    now.Add(10 * time.Minute),
	}
	s.mu.Unlock()

	http.Redirect(w, r, authURL, http.StatusFound)
}

func appendQuery(base string, key, value string) string {
	u, err := url.Parse(base)
	if err != nil {
		sep := "?"
		if strings.Contains(base, "?") {
			sep = "&"
		}
		return base + sep + url.QueryEscape(key) + "=" + url.QueryEscape(value)
	}
	q := u.Query()
	q.Set(key, value)
	u.RawQuery = q.Encode()
	return u.String()
}

func renderCallbackPage(w http.ResponseWriter, targetURL, title, message string) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	escapedTarget := html.EscapeString(targetURL)
	escapedTitle := html.EscapeString(title)
	escapedMsg := html.EscapeString(message)
	_, _ = fmt.Fprintf(w, `<!doctype html>
<html lang="zh-CN">
<head>
<meta charset="utf-8" />
<meta name="viewport" content="width=device-width,initial-scale=1" />
<title>%s</title>
<style>
body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0f1115;color:#e8ecf3;font:15px/1.6 -apple-system,BlinkMacSystemFont,"PingFang SC",sans-serif;padding:20px}
.box{max-width:420px;width:100%%;background:#1c2029;border:1px solid #2a2f3a;border-radius:18px;padding:24px;text-align:center}
h1{margin:0 0 8px;font-size:20px}
p{margin:0 0 18px;color:#8d95a5;font-size:13px}
a.btn{display:inline-block;padding:12px 22px;border-radius:12px;background:#4ade80;color:#0a1c10;font-weight:600;text-decoration:none}
</style>
</head>
<body>
<div class="box">
  <h1>%s</h1>
  <p>%s</p>
  <a class="btn" id="back" href="%s">返回 Better CQUPT</a>
</div>
<script>setTimeout(function(){ window.location.href = %q; }, 120);</script>
</body>
</html>`, escapedTitle, escapedTitle, escapedMsg, escapedTarget, targetURL)
}

func (s *Server) redirectOrRenderError(w http.ResponseWriter, r *http.Request, appRedirect, msg, title string) {
	target := appendQuery(appRedirect, "auth_error", msg)
	if strings.HasPrefix(appRedirect, "http://") || strings.HasPrefix(appRedirect, "https://") {
		http.Redirect(w, r, target, http.StatusFound)
		return
	}
	renderCallbackPage(w, target, title, msg)
}

func (s *Server) handleOIDCCallback(w http.ResponseWriter, r *http.Request) {
	q := r.URL.Query()
	stateKey := q.Get("state")
	code := q.Get("code")
	oidcErr := q.Get("error")

	s.mu.Lock()
	st, ok := s.states[stateKey]
	if ok {
		delete(s.states, stateKey)
	}
	s.mu.Unlock()

	if !ok || time.Now().After(st.ExpiresAt) {
		writeError(w, http.StatusBadRequest, "登录会话已过期或无效，请返回应用重试")
		return
	}

	if oidcErr != "" {
		desc := q.Get("error_description")
		if desc == "" {
			desc = oidcErr
		}
		s.redirectOrRenderError(w, r, st.AppRedirect, desc, "登录已取消")
		return
	}

	if code == "" {
		writeError(w, http.StatusBadRequest, "缺少 OIDC 授权码 code")
		return
	}

	info, err := s.oidcClient.ExchangeCode(r.Context(), code, st.CodeVerifier, st.Nonce)
	if err != nil {
		s.redirectOrRenderError(w, r, st.AppRedirect, "风梨通行证校验失败："+err.Error(), "登录失败")
		return
	}

	user, _, err := s.store.UpsertOIDCUser(info.Sub, info.DisplayName(), info.Email)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "保存用户信息失败")
		return
	}
	if user.Banned {
		s.redirectOrRenderError(w, r, st.AppRedirect, banMessage(user), "账号已被封禁")
		return
	}

	ticket := store.RandomHex(24)
	now := time.Now()
	s.mu.Lock()
	for k, v := range s.tickets {
		if now.After(v.ExpiresAt) {
			delete(s.tickets, k)
		}
	}
	s.tickets[ticket] = authTicket{
		UserID:    user.ID,
		ExpiresAt: now.Add(2 * time.Minute),
	}
	s.mu.Unlock()

	target := appendQuery(st.AppRedirect, "ticket", ticket)
	if strings.HasPrefix(st.AppRedirect, "http://") || strings.HasPrefix(st.AppRedirect, "https://") {
		http.Redirect(w, r, target, http.StatusFound)
		return
	}
	renderCallbackPage(w, target, "登录成功", "已完成风梨通行证授权，正在返回 Better CQUPT…")
}

func (s *Server) handleExchange(w http.ResponseWriter, r *http.Request) {
	var body struct {
		Ticket string `json:"ticket"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	body.Ticket = strings.TrimSpace(body.Ticket)
	if body.Ticket == "" {
		writeError(w, http.StatusBadRequest, "缺少登录凭据 ticket")
		return
	}

	s.mu.Lock()
	t, ok := s.tickets[body.Ticket]
	if ok {
		delete(s.tickets, body.Ticket)
	}
	s.mu.Unlock()

	if !ok || time.Now().After(t.ExpiresAt) {
		writeError(w, http.StatusUnauthorized, "登录凭据已过期，请重新登录")
		return
	}

	user, err := s.store.GetUser(t.UserID)
	if err != nil {
		writeError(w, http.StatusUnauthorized, "用户不存在")
		return
	}
	if user.Banned {
		writeError(w, http.StatusForbidden, banMessage(user))
		return
	}

	token, _, err := s.store.CreateSession(user.ID, s.cfg.SessionTTL)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "创建会话失败")
		return
	}

	writeJSON(w, http.StatusOK, map[string]any{
		"token": token,
		"user":  toUserDTO(user),
	})
}

func (s *Server) handleLogout(w http.ResponseWriter, r *http.Request) {
	_ = s.store.RevokeSession(bearerToken(r))
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleMe(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": toUserDTO(user)})
}

func (s *Server) handleBind(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		StudentNo string `json:"studentNo"`
		UnifyID   string `json:"unifyId"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	body.StudentNo = strings.TrimSpace(body.StudentNo)
	body.UnifyID = strings.TrimSpace(body.UnifyID)
	if !reStudentNo.MatchString(body.StudentNo) {
		writeError(w, http.StatusBadRequest, "学号必须是 10 位数字")
		return
	}
	if !reUnifyID.MatchString(body.UnifyID) {
		writeError(w, http.StatusBadRequest, "统一认证码必须是 7 位数字")
		return
	}

	updated, err := s.store.BindSchoolAccount(user.ID, body.StudentNo, body.UnifyID)
	if err != nil {
		if errors.Is(err, store.ErrAlreadyBound) {
			writeError(w, http.StatusConflict, "该学号或统一认证码已被其他风梨通行证绑定")
			return
		}
		writeError(w, http.StatusInternalServerError, "绑定校方账号失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": toUserDTO(updated)})
}

func (s *Server) handleUpdateProfile(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Username string `json:"username"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	name := strings.TrimSpace(body.Username)
	n := utf8.RuneCountInString(name)
	if n < 1 || n > 24 {
		writeError(w, http.StatusBadRequest, "用户名长度需为 1–24 个字符")
		return
	}
	updated, err := s.store.UpdateUsername(user.ID, name)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "修改用户名失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": toUserDTO(updated)})
}

func (s *Server) handleCurriculum(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	if !reStudentNo.MatchString(user.StudentNo) {
		writeError(w, http.StatusPreconditionRequired, "尚未绑定 10 位学号，请先完成校方账号绑定")
		return
	}

	forceRefresh := r.URL.Query().Get("refresh") == "1"
	if !forceRefresh {
		s.mu.Lock()
		entry, found := s.curCache[user.StudentNo]
		s.mu.Unlock()
		if found && time.Now().Before(entry.ExpiresAt) {
			w.Header().Set("Content-Type", "application/json; charset=utf-8")
			w.WriteHeader(http.StatusOK)
			_, _ = w.Write(entry.Body)
			return
		}
	}

	raw, status, err := s.fetchUpstreamCurriculum(r.Context(), user.StudentNo)
	if err != nil {
		writeError(w, http.StatusBadGateway, "课表上游服务请求失败："+err.Error())
		return
	}
	if status == http.StatusNotFound {
		writeError(w, http.StatusNotFound, "暂未找到该学号的课表")
		return
	}
	if status < 200 || status >= 300 {
		writeError(w, http.StatusBadGateway, fmt.Sprintf("课表上游服务返回异常（HTTP %d）", status))
		return
	}

	s.mu.Lock()
	s.curCache[user.StudentNo] = curriculumCacheEntry{
		Body:      raw,
		ExpiresAt: time.Now().Add(5 * time.Minute),
	}
	s.mu.Unlock()

	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	_, _ = w.Write(raw)
}

func (s *Server) fetchUpstreamCurriculum(ctx context.Context, studentNo string) ([]byte, int, error) {
	endpoint := fmt.Sprintf("%s/%s/curriculum.json", s.cfg.CurriculumUpstreamBase, studentNo)
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return nil, 0, err
	}
	req.Header.Set("Accept", "application/json")
	resp, err := s.httpClient.Do(req)
	if err != nil {
		return nil, 0, err
	}
	defer resp.Body.Close()
	body, err := io.ReadAll(io.LimitReader(resp.Body, 4<<20))
	if err != nil {
		return nil, resp.StatusCode, err
	}
	return body, resp.StatusCode, nil
}

func (s *Server) handleListTodos(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	todos, err := s.store.ListTodos(user.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取待办失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"todos": todos})
}

func (s *Server) handleCreateTodo(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body store.Todo
	if err := json.NewDecoder(io.LimitReader(r.Body, 16384)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	body.Title = strings.TrimSpace(body.Title)
	body.Note = strings.TrimSpace(body.Note)
	if body.Title == "" || body.Week < 1 || body.Week > 60 || body.Day < 1 || body.Day > 7 || len(body.Periods) == 0 || body.Date == "" {
		writeError(w, http.StatusBadRequest, "待办参数不完整或无效")
		return
	}

	created, err := s.store.AddTodo(user.ID, body)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "保存待办失败")
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"todo": created})
}

func (s *Server) handleDeleteTodo(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	id := strings.TrimSpace(r.PathValue("id"))
	if id == "" {
		writeError(w, http.StatusBadRequest, "缺少待办 ID")
		return
	}
	removed, err := s.store.DeleteTodo(user.ID, id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "删除待办失败")
		return
	}
	if !removed {
		writeError(w, http.StatusNotFound, "待办不存在")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

// --- Friends & Messages ---

func (s *Server) handleListFriends(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	friends, tempChats, incoming, outgoing, err := s.store.ListFriendsAndRequests(user.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取好友列表失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"friends":   friends,
		"tempChats": tempChats,
		"incoming":  incoming,
		"outgoing":  outgoing,
	})
}

func (s *Server) handleFriendRequest(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		Query    string `json:"query"`
		ToUserID string `json:"toUserId"`
		Note     string `json:"note"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	q := strings.TrimSpace(body.Query)
	toUID := strings.TrimSpace(body.ToUserID)
	if toUID == "" && !reStudentNo.MatchString(q) && !reUnifyID.MatchString(q) {
		writeError(w, http.StatusBadRequest, "请输入 10 位学号或 7 位统一认证码")
		return
	}
	note := strings.TrimSpace(body.Note)
	if utf8.RuneCountInString(note) > 60 {
		writeError(w, http.StatusBadRequest, "验证附言不能超过 60 字")
		return
	}
	note = censor.Replace(note)

	fr, err := s.store.CreateFriendRequest(user.ID, q, toUID, note)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "未找到该学号或统一认证码对应的用户")
		case errors.Is(err, store.ErrCannotAddSelf):
			writeError(w, http.StatusBadRequest, "不能添加自己为好友")
		case errors.Is(err, store.ErrAlreadyFriends):
			writeError(w, http.StatusConflict, "你们已经是好友了")
		case errors.Is(err, store.ErrRequestPending):
			writeError(w, http.StatusConflict, "已有待处理的好友申请")
		case errors.Is(err, store.ErrUserBanned):
			writeError(w, http.StatusForbidden, "对方账号状态异常，无法添加")
		case errors.Is(err, store.ErrBlocked):
			writeError(w, http.StatusForbidden, "无法向对方发送好友申请")
		default:
			writeError(w, http.StatusInternalServerError, "发送好友申请失败")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"request": fr})
}

func (s *Server) handleRespondFriendRequest(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	reqID := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		Accept bool `json:"accept"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 2048)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	fr, err := s.store.RespondFriendRequest(user.ID, reqID, body.Accept)
	if err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "好友申请不存在或已处理")
			return
		}
		writeError(w, http.StatusInternalServerError, "处理好友申请失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"request": fr})
}

func (s *Server) handleRemoveFriend(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	peerID := strings.TrimSpace(r.PathValue("userId"))
	if err := s.store.RemoveFriend(user.ID, peerID); err != nil {
		if errors.Is(err, store.ErrSystemProtected) {
			writeError(w, http.StatusForbidden, "系统提醒为默认联系人，无法删除")
			return
		}
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "好友关系不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "删除好友失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleBlockUser(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		UserID string `json:"userId"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 2048)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	targetID := strings.TrimSpace(body.UserID)
	if targetID == "" {
		writeError(w, http.StatusBadRequest, "缺少 userId")
		return
	}
	if err := s.store.BlockUser(user.ID, targetID); err != nil {
		if errors.Is(err, store.ErrSystemProtected) {
			writeError(w, http.StatusForbidden, "不能屏蔽系统提醒账号")
			return
		}
		if errors.Is(err, store.ErrCannotAddSelf) {
			writeError(w, http.StatusBadRequest, "不能屏蔽自己")
			return
		}
		writeError(w, http.StatusInternalServerError, "屏蔽失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleUnblockUser(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	targetID := strings.TrimSpace(r.PathValue("userId"))
	if err := s.store.UnblockUser(user.ID, targetID); err != nil {
		writeError(w, http.StatusInternalServerError, "取消屏蔽失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) getCachedOrFetchCurriculum(ctx context.Context, studentNo string) ([]byte, error) {
	s.mu.Lock()
	entry, found := s.curCache[studentNo]
	s.mu.Unlock()
	if found && time.Now().Before(entry.ExpiresAt) {
		return entry.Body, nil
	}
	raw, status, err := s.fetchUpstreamCurriculum(ctx, studentNo)
	if err != nil || status < 200 || status >= 300 {
		return nil, fmt.Errorf("upstream status %d: %v", status, err)
	}
	s.mu.Lock()
	s.curCache[studentNo] = curriculumCacheEntry{
		Body:      raw,
		ExpiresAt: time.Now().Add(15 * time.Minute),
	}
	s.mu.Unlock()
	return raw, nil
}

func hasLessonAt(rawJSON []byte, week, day, period int, date string) bool {
	var parsed struct {
		Instances []struct {
			Week    int    `json:"week"`
			Day     int    `json:"day"`
			Date    string `json:"date"`
			Periods []int  `json:"periods"`
		} `json:"instances"`
	}
	if err := json.Unmarshal(rawJSON, &parsed); err != nil {
		return false
	}
	for _, ins := range parsed.Instances {
		sameSlot := (ins.Week == week && ins.Day == day) || (date != "" && ins.Date == date)
		if !sameSlot {
			continue
		}
		for _, p := range ins.Periods {
			if p == period {
				return true
			}
		}
	}
	return false
}

func (s *Server) handleFreePeers(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	week, _ := strconv.Atoi(r.URL.Query().Get("week"))
	day, _ := strconv.Atoi(r.URL.Query().Get("day"))
	period, _ := strconv.Atoi(r.URL.Query().Get("period"))
	date := strings.TrimSpace(r.URL.Query().Get("date"))
	if week < 1 || week > 60 || day < 1 || day > 7 || period < 1 || period > 16 {
		writeError(w, http.StatusBadRequest, "缺少有效的周次、星期或节次参数")
		return
	}

	candidates, err := s.store.ListFreeCandidates(user.ID, week, day, period, date)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "查询空闲同学失败")
		return
	}

	// Check each candidate's curriculum concurrently (capped concurrency).
	free := make([]store.FreePeer, 0, len(candidates))
	var resMu sync.Mutex
	var wg sync.WaitGroup
	sem := make(chan struct{}, 6)
	for _, cand := range candidates {
		wg.Add(1)
		sem <- struct{}{}
		go func(c store.FreePeer) {
			defer wg.Done()
			defer func() { <-sem }()
			raw, err := s.getCachedOrFetchCurriculum(r.Context(), c.StudentNo)
			if err != nil {
				// Skip users whose curriculum cannot be verified.
				return
			}
			if !hasLessonAt(raw, week, day, period, date) {
				resMu.Lock()
				free = append(free, c)
				resMu.Unlock()
			}
		}(cand)
	}
	wg.Wait()

	writeJSON(w, http.StatusOK, map[string]any{"peers": free})
}

func (s *Server) handleListMessages(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	peerID := strings.TrimSpace(r.URL.Query().Get("peerId"))
	if peerID == "" {
		writeError(w, http.StatusBadRequest, "缺少 peerId")
		return
	}
	if blocked, err := s.store.IsBlockedBetween(user.ID, peerID); err != nil {
		writeError(w, http.StatusInternalServerError, "校验屏蔽状态失败")
		return
	} else if blocked {
		writeError(w, http.StatusForbidden, "已屏蔽，无法查看或发送消息")
		return
	}
	friends, _ := s.store.AreFriends(user.ID, peerID)
	afterID, _ := strconv.ParseInt(r.URL.Query().Get("afterId"), 10, 64)
	msgs, err := s.store.ListMessages(user.ID, peerID, afterID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取消息失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"messages": msgs,
		"isFriend": friends,
	})
}

func (s *Server) handleSendMessage(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	var body struct {
		ToUserID string `json:"toUserId"`
		Content  string `json:"content"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 8192)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	body.ToUserID = strings.TrimSpace(body.ToUserID)
	content := strings.TrimSpace(body.Content)
	if body.ToUserID == "" {
		writeError(w, http.StatusBadRequest, "缺少接收方 toUserId")
		return
	}
	n := utf8.RuneCountInString(content)
	if n == 0 {
		writeError(w, http.StatusBadRequest, "消息内容不能为空")
		return
	}
	if n > MaxMessageRunes {
		writeError(w, http.StatusBadRequest, fmt.Sprintf("单条消息不能超过 %d 字", MaxMessageRunes))
		return
	}
	if !s.checkMessageRateLimit(user.ID) {
		writeError(w, http.StatusTooManyRequests, fmt.Sprintf("发送过于频繁，每分钟最多发送 %d 条消息", RateLimitMax))
		return
	}
	content = censor.Replace(content)

	msg, err := s.store.SendMessage(user.ID, body.ToUserID, content)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrBlocked):
			writeError(w, http.StatusForbidden, "无法发送消息（已被屏蔽或你已屏蔽对方）")
		case errors.Is(err, store.ErrTempMsgLimit):
			writeError(w, http.StatusForbidden, "对方回复前最多只能发送 1 条临时消息")
		case errors.Is(err, store.ErrUserBanned):
			writeError(w, http.StatusForbidden, "对方账号已被封禁，无法发送消息")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "接收用户不存在")
		default:
			writeError(w, http.StatusInternalServerError, "发送消息失败")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"message": msg})
}

// --- Generic Group Chat ---

func (s *Server) handleListGroups(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groups, err := s.store.ListUserGroups(user.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取群聊列表失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"groups": groups,
	})
}

func (s *Server) handleListGroupMessages(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	var afterID int64
	if raw := strings.TrimSpace(r.URL.Query().Get("afterId")); raw != "" {
		if v, err := strconv.ParseInt(raw, 10, 64); err == nil && v >= 0 {
			afterID = v
		}
	}
	info, err := s.store.GetGroupInfoForUser(groupID, user.ID)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "群聊不存在")
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "你不在该群聊中")
		default:
			writeError(w, http.StatusInternalServerError, "读取群聊信息失败")
		}
		return
	}
	msgs, err := s.store.ListGroupMessages(groupID, user.ID, afterID, 100)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "拉取群聊消息失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"group":    info,
		"messages": msgs,
		"myRole":   info.MyRole,
		"isOwner":  info.MyRole == store.GroupRoleOwner,
	})
}

func (s *Server) handleSendGroupMessage(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		Content string `json:"content"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 8192)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	content := strings.TrimSpace(body.Content)
	n := utf8.RuneCountInString(content)
	if n == 0 {
		writeError(w, http.StatusBadRequest, "消息内容不能为空")
		return
	}
	if n > MaxMessageRunes {
		writeError(w, http.StatusBadRequest, fmt.Sprintf("单条消息不能超过 %d 字", MaxMessageRunes))
		return
	}
	if !s.checkMessageRateLimit(user.ID) {
		writeError(w, http.StatusTooManyRequests, fmt.Sprintf("发送过于频繁，每分钟最多发送 %d 条消息", RateLimitMax))
		return
	}
	content = censor.Replace(content)

	msg, err := s.store.SendGroupMessage(groupID, user.ID, content)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrUserBanned):
			writeError(w, http.StatusForbidden, "当前账号已被封禁，无法发言")
		case errors.Is(err, store.ErrGroupMuted):
			writeError(w, http.StatusForbidden, "已开启全员禁言，仅群主和管理员可发言")
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "你不在该群聊中")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "群聊不存在")
		default:
			writeError(w, http.StatusInternalServerError, "发送群聊消息失败")
		}
		return
	}
	writeJSON(w, http.StatusCreated, map[string]any{"message": msg})
}

func (s *Server) handleDeleteGroupMessage(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	msgID, err := strconv.ParseInt(strings.TrimSpace(r.PathValue("msgId")), 10, 64)
	if err != nil || msgID <= 0 {
		writeError(w, http.StatusBadRequest, "无效的消息 ID")
		return
	}
	if err := s.store.DeleteGroupMessage(groupID, msgID, user.ID); err != nil {
		switch {
		case errors.Is(err, store.ErrRecallExpired):
			writeError(w, http.StatusForbidden, "普通成员仅可删除 2 分钟内发送的消息")
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "无权删除该消息")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "消息不存在")
		default:
			writeError(w, http.StatusInternalServerError, "删除群聊消息失败")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

func (s *Server) handleListGroupMembers(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	info, err := s.store.GetGroupInfoForUser(groupID, user.ID)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "群聊不存在")
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "你不在该群聊中")
		default:
			writeError(w, http.StatusInternalServerError, "读取群信息失败")
		}
		return
	}
	members, err := s.store.ListGroupMembers(groupID, user.ID)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取群成员失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{
		"group":   info,
		"members": members,
	})
}

func (s *Server) handleSetGroupAdmin(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		UserID  string `json:"userId"`
		IsAdmin bool   `json:"isAdmin"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	targetID := strings.TrimSpace(body.UserID)
	if targetID == "" {
		writeError(w, http.StatusBadRequest, "缺少 userId")
		return
	}
	member, err := s.store.SetGroupAdmin(groupID, user.ID, targetID, body.IsAdmin)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "只有群主可以设置或取消管理员")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "目标成员不在该群聊中")
		default:
			writeError(w, http.StatusInternalServerError, "更新管理员失败")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"member": member})
}

func (s *Server) handleSetGroupMute(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		AllMuted bool `json:"allMuted"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 2048)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	info, err := s.store.SetGroupAllMuted(groupID, user.ID, body.AllMuted)
	if err != nil {
		switch {
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "只有群主和管理员可以开关全员禁言")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "群聊不存在")
		default:
			writeError(w, http.StatusInternalServerError, "更新禁言状态失败")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"group": info})
}

func (s *Server) handleLeaveGroup(w http.ResponseWriter, r *http.Request) {
	user, ok := s.requireUser(w, r)
	if !ok {
		return
	}
	groupID := strings.TrimSpace(r.PathValue("id"))
	if err := s.store.LeaveGroup(groupID, user.ID); err != nil {
		switch {
		case errors.Is(err, store.ErrCannotLeaveGroup):
			writeError(w, http.StatusForbidden, "该群为默认全员群或你是群主，不可退出")
		case errors.Is(err, store.ErrForbidden):
			writeError(w, http.StatusForbidden, "你不在该群聊中")
		case errors.Is(err, store.ErrNotFound):
			writeError(w, http.StatusNotFound, "群聊不存在")
		default:
			writeError(w, http.StatusInternalServerError, "退出群聊失败")
		}
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// --- Admin ---

func (s *Server) handleAdminPage(w http.ResponseWriter, _ *http.Request) {
	w.Header().Set("Content-Type", "text/html; charset=utf-8")
	w.WriteHeader(http.StatusOK)
	_, _ = io.WriteString(w, adminHTML)
}

func (s *Server) handleAdminOverview(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	ov, err := s.store.AdminOverview()
	if err != nil {
		writeError(w, http.StatusInternalServerError, "读取后台数据失败")
		return
	}
	writeJSON(w, http.StatusOK, ov)
}

func (s *Server) handleAdminBroadcast(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	var body struct {
		Content string `json:"content"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 8192)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	content := strings.TrimSpace(body.Content)
	n := utf8.RuneCountInString(content)
	if n == 0 {
		writeError(w, http.StatusBadRequest, "群发内容不能为空")
		return
	}
	if n > 500 {
		writeError(w, http.StatusBadRequest, "群发内容不能超过 500 字")
		return
	}
	sent, err := s.store.BroadcastFromSystem(content)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "群发失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "sent": sent})
}

func (s *Server) handleAdminUpdateUser(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	id := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		Username  string `json:"username"`
		Email     string `json:"email"`
		StudentNo string `json:"studentNo"`
		UnifyID   string `json:"unifyId"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	body.Username = strings.TrimSpace(body.Username)
	body.Email = strings.TrimSpace(body.Email)
	body.StudentNo = strings.TrimSpace(body.StudentNo)
	body.UnifyID = strings.TrimSpace(body.UnifyID)
	if body.Username == "" {
		writeError(w, http.StatusBadRequest, "用户名不能为空")
		return
	}
	if body.StudentNo != "" && !reStudentNo.MatchString(body.StudentNo) {
		writeError(w, http.StatusBadRequest, "学号必须是 10 位数字或留空")
		return
	}
	if body.UnifyID != "" && !reUnifyID.MatchString(body.UnifyID) {
		writeError(w, http.StatusBadRequest, "统一认证码必须是 7 位数字或留空")
		return
	}
	updated, err := s.store.AdminUpdateUser(id, body.Username, body.Email, body.StudentNo, body.UnifyID)
	if err != nil {
		if errors.Is(err, store.ErrAlreadyBound) {
			writeError(w, http.StatusConflict, "该学号或统一认证码已被其他用户绑定")
			return
		}
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "用户不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "更新用户失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": updated})
}

func (s *Server) handleAdminBanUser(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	id := strings.TrimSpace(r.PathValue("id"))
	var body struct {
		Banned bool   `json:"banned"`
		Reason string `json:"reason"`
	}
	if err := json.NewDecoder(io.LimitReader(r.Body, 4096)).Decode(&body); err != nil {
		writeError(w, http.StatusBadRequest, "请求格式错误")
		return
	}
	updated, err := s.store.SetUserBanned(id, body.Banned, body.Reason)
	if err != nil {
		if errors.Is(err, store.ErrSystemProtected) {
			writeError(w, http.StatusForbidden, "系统提醒账号受保护，不能封禁")
			return
		}
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "用户不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "更新封禁状态失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]any{"user": updated})
}

func (s *Server) handleAdminDeleteUser(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	id := strings.TrimSpace(r.PathValue("id"))
	if err := s.store.DeleteUser(id); err != nil {
		if errors.Is(err, store.ErrSystemProtected) {
			writeError(w, http.StatusForbidden, "系统提醒账号受保护，不能删除")
			return
		}
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "用户不存在")
			return
		}
		writeError(w, http.StatusInternalServerError, "删除用户失败")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}

func (s *Server) handleAdminDeleteMessage(w http.ResponseWriter, r *http.Request) {
	if !s.requireAdmin(w, r) {
		return
	}
	id, err := strconv.ParseInt(strings.TrimSpace(r.PathValue("id")), 10, 64)
	if err != nil || id <= 0 {
		writeError(w, http.StatusBadRequest, "无效的消息 ID")
		return
	}
	ok, err := s.store.DeleteMessage(id)
	if err != nil {
		writeError(w, http.StatusInternalServerError, "删除消息失败")
		return
	}
	if !ok {
		writeError(w, http.StatusNotFound, "消息不存在")
		return
	}
	writeJSON(w, http.StatusOK, map[string]bool{"ok": true})
}
