package oidc

import (
	"context"
	"crypto/rand"
	"crypto/sha256"
	"encoding/base64"
	"encoding/json"
	"errors"
	"fmt"
	"io"
	"net/http"
	"net/url"
	"strings"
	"sync"
	"time"
)

type DiscoveryDoc struct {
	Issuer                string `json:"issuer"`
	AuthorizationEndpoint string `json:"authorization_endpoint"`
	TokenEndpoint         string `json:"token_endpoint"`
	UserinfoEndpoint      string `json:"userinfo_endpoint"`
}

type TokenResponse struct {
	AccessToken string `json:"access_token"`
	TokenType   string `json:"token_type"`
	IDToken     string `json:"id_token"`
	ExpiresIn   int    `json:"expires_in"`
	Scope       string `json:"scope"`
	Error       string `json:"error"`
	ErrorDesc   string `json:"error_description"`
}

type UserInfo struct {
	Sub               string `json:"sub"`
	PreferredUsername string `json:"preferred_username"`
	Name              string `json:"name"`
	Nickname          string `json:"nickname"`
	Email             string `json:"email"`
	Picture           string `json:"picture"`
}

func (u UserInfo) DisplayName() string {
	for _, s := range []string{u.Nickname, u.Name, u.PreferredUsername, u.Email, u.Sub} {
		if strings.TrimSpace(s) != "" {
			return strings.TrimSpace(s)
		}
	}
	return "风梨用户"
}

type Client struct {
	Issuer       string
	ClientID     string
	ClientSecret string
	RedirectURI  string
	Scopes       []string
	HTTPClient   *http.Client

	mu        sync.Mutex
	doc       *DiscoveryDoc
	docExpiry time.Time
}

func NewClient(issuer, clientID, clientSecret, redirectURI string, scopes []string) *Client {
	return &Client{
		Issuer:       strings.TrimRight(issuer, "/"),
		ClientID:     clientID,
		ClientSecret: clientSecret,
		RedirectURI:  redirectURI,
		Scopes:       scopes,
		HTTPClient:   &http.Client{Timeout: 15 * time.Second},
	}
}

func (c *Client) Discover(ctx context.Context) (DiscoveryDoc, error) {
	c.mu.Lock()
	if c.doc != nil && time.Now().Before(c.docExpiry) {
		doc := *c.doc
		c.mu.Unlock()
		return doc, nil
	}
	c.mu.Unlock()

	endpoint := c.Issuer + "/.well-known/openid-configuration"
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return DiscoveryDoc{}, err
	}
	req.Header.Set("Accept", "application/json")

	resp, err := c.HTTPClient.Do(req)
	if err != nil {
		return DiscoveryDoc{}, fmt.Errorf("oidc discovery request failed: %w", err)
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 1024))
		return DiscoveryDoc{}, fmt.Errorf("oidc discovery HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}

	var doc DiscoveryDoc
	if err := json.NewDecoder(resp.Body).Decode(&doc); err != nil {
		return DiscoveryDoc{}, fmt.Errorf("decode oidc discovery: %w", err)
	}
	if doc.AuthorizationEndpoint == "" || doc.TokenEndpoint == "" {
		return DiscoveryDoc{}, errors.New("oidc discovery missing authorization_endpoint or token_endpoint")
	}

	c.mu.Lock()
	c.doc = &doc
	c.docExpiry = time.Now().Add(15 * time.Minute)
	c.mu.Unlock()

	return doc, nil
}

func GeneratePKCE() (verifier, challenge string) {
	buf := make([]byte, 32)
	_, _ = rand.Read(buf)
	verifier = base64.RawURLEncoding.EncodeToString(buf)
	sum := sha256.Sum256([]byte(verifier))
	challenge = base64.RawURLEncoding.EncodeToString(sum[:])
	return verifier, challenge
}

func (c *Client) BuildAuthURL(ctx context.Context, state, nonce, codeChallenge string) (string, error) {
	if c.ClientID == "" {
		return "", errors.New("OIDC_CLIENT_ID is not configured on server")
	}
	doc, err := c.Discover(ctx)
	if err != nil {
		return "", err
	}
	u, err := url.Parse(doc.AuthorizationEndpoint)
	if err != nil {
		return "", err
	}
	q := u.Query()
	q.Set("response_type", "code")
	q.Set("client_id", c.ClientID)
	q.Set("redirect_uri", c.RedirectURI)
	q.Set("scope", strings.Join(c.Scopes, " "))
	q.Set("state", state)
	q.Set("nonce", nonce)
	if codeChallenge != "" {
		q.Set("code_challenge", codeChallenge)
		q.Set("code_challenge_method", "S256")
	}
	u.RawQuery = q.Encode()
	return u.String(), nil
}

func (c *Client) ExchangeCode(ctx context.Context, code, codeVerifier, expectedNonce string) (UserInfo, error) {
	doc, err := c.Discover(ctx)
	if err != nil {
		return UserInfo{}, err
	}

	form := url.Values{}
	form.Set("grant_type", "authorization_code")
	form.Set("code", code)
	form.Set("redirect_uri", c.RedirectURI)
	form.Set("client_id", c.ClientID)
	if c.ClientSecret != "" {
		form.Set("client_secret", c.ClientSecret)
	}
	if codeVerifier != "" {
		form.Set("code_verifier", codeVerifier)
	}

	req, err := http.NewRequestWithContext(ctx, http.MethodPost, doc.TokenEndpoint, strings.NewReader(form.Encode()))
	if err != nil {
		return UserInfo{}, err
	}
	req.Header.Set("Content-Type", "application/x-www-form-urlencoded")
	req.Header.Set("Accept", "application/json")

	resp, err := c.HTTPClient.Do(req)
	if err != nil {
		return UserInfo{}, fmt.Errorf("oidc token exchange failed: %w", err)
	}
	defer resp.Body.Close()

	body, err := io.ReadAll(io.LimitReader(resp.Body, 1<<20))
	if err != nil {
		return UserInfo{}, err
	}
	var tok TokenResponse
	if err := json.Unmarshal(body, &tok); err != nil {
		return UserInfo{}, fmt.Errorf("decode token response (HTTP %d): %w", resp.StatusCode, err)
	}
	if resp.StatusCode < 200 || resp.StatusCode >= 300 || tok.Error != "" {
		return UserInfo{}, fmt.Errorf("oidc token error (HTTP %d): %s %s", resp.StatusCode, tok.Error, tok.ErrorDesc)
	}

	var idClaims UserInfo
	if tok.IDToken != "" {
		claims, err := parseAndCheckIDToken(tok.IDToken, doc.Issuer, c.ClientID, expectedNonce)
		if err != nil {
			return UserInfo{}, err
		}
		idClaims = claims
	}

	// Authoritatively fetch UserInfo from upstream provider using the access token.
	if doc.UserinfoEndpoint != "" && tok.AccessToken != "" {
		info, err := c.fetchUserInfo(ctx, doc.UserinfoEndpoint, tok.AccessToken)
		if err == nil && info.Sub != "" {
			if idClaims.Sub != "" && info.Sub != idClaims.Sub {
				return UserInfo{}, errors.New("oidc sub mismatch between id_token and userinfo")
			}
			return info, nil
		}
		if idClaims.Sub == "" {
			return UserInfo{}, fmt.Errorf("oidc userinfo failed: %w", err)
		}
	}

	if idClaims.Sub == "" {
		return UserInfo{}, errors.New("oidc provider returned neither valid id_token nor userinfo sub")
	}
	return idClaims, nil
}

func (c *Client) fetchUserInfo(ctx context.Context, endpoint, accessToken string) (UserInfo, error) {
	req, err := http.NewRequestWithContext(ctx, http.MethodGet, endpoint, nil)
	if err != nil {
		return UserInfo{}, err
	}
	req.Header.Set("Authorization", "Bearer "+accessToken)
	req.Header.Set("Accept", "application/json")

	resp, err := c.HTTPClient.Do(req)
	if err != nil {
		return UserInfo{}, err
	}
	defer resp.Body.Close()

	if resp.StatusCode < 200 || resp.StatusCode >= 300 {
		body, _ := io.ReadAll(io.LimitReader(resp.Body, 512))
		return UserInfo{}, fmt.Errorf("userinfo HTTP %d: %s", resp.StatusCode, strings.TrimSpace(string(body)))
	}
	var info UserInfo
	if err := json.NewDecoder(resp.Body).Decode(&info); err != nil {
		return UserInfo{}, err
	}
	return info, nil
}

type rawIDClaims struct {
	Iss               string `json:"iss"`
	Sub               string `json:"sub"`
	Aud               any    `json:"aud"`
	Exp               int64  `json:"exp"`
	Nonce             string `json:"nonce"`
	PreferredUsername string `json:"preferred_username"`
	Name              string `json:"name"`
	Nickname          string `json:"nickname"`
	Email             string `json:"email"`
	Picture           string `json:"picture"`
}

func parseAndCheckIDToken(jwtStr, expectedIssuer, expectedClientID, expectedNonce string) (UserInfo, error) {
	parts := strings.Split(jwtStr, ".")
	if len(parts) < 2 {
		return UserInfo{}, errors.New("malformed id_token")
	}
	payload, err := base64.RawURLEncoding.DecodeString(parts[1])
	if err != nil {
		return UserInfo{}, fmt.Errorf("decode id_token payload: %w", err)
	}
	var claims rawIDClaims
	if err := json.Unmarshal(payload, &claims); err != nil {
		return UserInfo{}, fmt.Errorf("unmarshal id_token claims: %w", err)
	}
	if claims.Sub == "" {
		return UserInfo{}, errors.New("id_token missing sub")
	}
	if expectedIssuer != "" && strings.TrimRight(claims.Iss, "/") != strings.TrimRight(expectedIssuer, "/") {
		return UserInfo{}, fmt.Errorf("id_token issuer mismatch: got %q", claims.Iss)
	}
	if claims.Exp > 0 && time.Now().Unix() > claims.Exp+60 {
		return UserInfo{}, errors.New("id_token expired")
	}
	if expectedNonce != "" && claims.Nonce != "" && claims.Nonce != expectedNonce {
		return UserInfo{}, errors.New("id_token nonce mismatch")
	}
	if expectedClientID != "" && !audMatches(claims.Aud, expectedClientID) {
		return UserInfo{}, errors.New("id_token audience mismatch")
	}
	return UserInfo{
		Sub:               claims.Sub,
		PreferredUsername: claims.PreferredUsername,
		Name:              claims.Name,
		Nickname:          claims.Nickname,
		Email:             claims.Email,
		Picture:           claims.Picture,
	}, nil
}

func audMatches(aud any, clientID string) bool {
	switch v := aud.(type) {
	case string:
		return v == clientID
	case []any:
		for _, item := range v {
			if s, ok := item.(string); ok && s == clientID {
				return true
			}
		}
	}
	return false
}
