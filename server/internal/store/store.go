package store

import (
	"crypto/rand"
	"crypto/sha256"
	"database/sql"
	"encoding/hex"
	"encoding/json"
	"errors"
	"os"
	"path/filepath"
	"strings"
	"time"

	_ "modernc.org/sqlite"
)

var (
	ErrNotFound         = errors.New("not found")
	ErrAlreadyBound     = errors.New("student_no or unify_id already bound to another account")
	ErrAlreadyFriends   = errors.New("already friends")
	ErrRequestPending   = errors.New("friend request already pending")
	ErrCannotAddSelf    = errors.New("cannot add yourself")
	ErrNotFriends       = errors.New("not friends")
	ErrUserBanned       = errors.New("user is banned")
	ErrSystemProtected  = errors.New("system account cannot be modified or removed")
	ErrBlocked          = errors.New("user is blocked")
	ErrTempMsgLimit     = errors.New("temp message limit reached before reply")
	ErrForbidden        = errors.New("forbidden")
	ErrRecallExpired    = errors.New("message can only be deleted within 2 minutes")
	ErrGroupMuted       = errors.New("group is muted for regular members")
	ErrCannotLeaveGroup = errors.New("cannot leave this group")
)

const (
	MessageRetention     = 7 * 24 * time.Hour
	UserDeleteWindow     = 2 * time.Minute
	SystemUserID         = "1"
	SystemUserOIDCSub    = "system:1"
	SystemUserName       = "系统提醒"
	AllGroupID           = "all"
	AllGroupName         = "全员群"
	AllGroupOwnerUnifyID = "1706868"
	GroupRoleOwner       = "owner"
	GroupRoleAdmin       = "admin"
	GroupRoleMember      = "member"
)

type User struct {
	ID             string    `json:"id"`
	OIDCSub        string    `json:"oidcSub"`
	Username       string    `json:"username"`
	UsernameCustom bool      `json:"usernameCustom"`
	Email          string    `json:"email"`
	StudentNo      string    `json:"studentNo"`
	UnifyID        string    `json:"unifyId"`
	Banned         bool      `json:"banned"`
	BanReason      string    `json:"banReason"`
	CreatedAt      time.Time `json:"createdAt"`
	UpdatedAt      time.Time `json:"updatedAt"`
}

func (u User) Bound() bool {
	return u.StudentNo != "" && u.UnifyID != ""
}

type Session struct {
	TokenHash string    `json:"tokenHash"`
	UserID    string    `json:"userId"`
	CreatedAt time.Time `json:"createdAt"`
	ExpiresAt time.Time `json:"expiresAt"`
}

type Todo struct {
	ID        string `json:"id"`
	UserID    string `json:"userId,omitempty"`
	Week      int    `json:"week"`
	Day       int    `json:"day"`
	Periods   []int  `json:"periods"`
	Date      string `json:"date"`
	StartTime string `json:"startTime"`
	EndTime   string `json:"endTime"`
	Title     string `json:"title"`
	Note      string `json:"note"`
	CreatedAt string `json:"createdAt"`
}

type FriendInfo struct {
	UserID        string `json:"userId"`
	Username      string `json:"username"`
	StudentNo     string `json:"studentNo"`
	UnifyID       string `json:"unifyId"`
	LastMessage   string `json:"lastMessage,omitempty"`
	LastMessageAt int64  `json:"lastMessageAt,omitempty"`
	Since         string `json:"since"`
	IsTemp        bool   `json:"isTemp,omitempty"`
}

type FreePeer struct {
	UserID    string `json:"userId"`
	Username  string `json:"username"`
	StudentNo string `json:"studentNo"`
	IsFriend  bool   `json:"isFriend"`
}

type FriendRequest struct {
	ID           string `json:"id"`
	FromUserID   string `json:"fromUserId"`
	FromUsername string `json:"fromUsername,omitempty"`
	FromStudent  string `json:"fromStudentNo,omitempty"`
	ToUserID     string `json:"toUserId"`
	ToUsername   string `json:"toUsername,omitempty"`
	ToStudent    string `json:"toStudentNo,omitempty"`
	Note         string `json:"note"`
	Status       string `json:"status"`
	CreatedAt    string `json:"createdAt"`
}

type Message struct {
	ID         int64  `json:"id"`
	FromUserID string `json:"fromUserId"`
	ToUserID   string `json:"toUserId"`
	Content    string `json:"content"`
	CreatedAt  int64  `json:"createdAt"` // Unix ms
}

type GroupInfo struct {
	ID            string `json:"id"`
	Name          string `json:"name"`
	OwnerUnifyID  string `json:"ownerUnifyId,omitempty"`
	OwnerUserID   string `json:"ownerUserId,omitempty"`
	OwnerUsername string `json:"ownerUsername,omitempty"`
	IsAllGroup    bool   `json:"isAllGroup"`
	CanLeave      bool   `json:"canLeave"`
	AllMuted      bool   `json:"allMuted"`
	MyRole        string `json:"myRole"`
	MemberCount   int    `json:"memberCount"`
	LastMessage   string `json:"lastMessage,omitempty"`
	LastSender    string `json:"lastSender,omitempty"`
	LastMessageAt int64  `json:"lastMessageAt,omitempty"`
}

type GroupMember struct {
	UserID    string `json:"userId"`
	Username  string `json:"username"`
	StudentNo string `json:"studentNo,omitempty"`
	UnifyID   string `json:"unifyId,omitempty"`
	Role      string `json:"role"`
	JoinedAt  string `json:"joinedAt"`
}

type GroupMessage struct {
	ID          int64  `json:"id"`
	GroupID     string `json:"groupId"`
	FromUserID  string `json:"fromUserId"`
	FromName    string `json:"fromUsername"`
	FromUnifyID string `json:"fromUnifyId,omitempty"`
	FromRole    string `json:"fromRole,omitempty"`
	IsOwner     bool   `json:"isOwner,omitempty"`
	Content     string `json:"content"`
	CreatedAt   int64  `json:"createdAt"` // Unix ms
}

type AdminOverview struct {
	Users          []User          `json:"users"`
	Todos          []Todo          `json:"todos"`
	Friendships    []AdminFriendship `json:"friendships"`
	FriendRequests []FriendRequest `json:"friendRequests"`
	Messages       []Message       `json:"messages"`
	ActiveSessions int             `json:"activeSessions"`
}

type AdminFriendship struct {
	UserA     string `json:"userA"`
	UserB     string `json:"userB"`
	CreatedAt string `json:"createdAt"`
}

// Store wraps a SQLite database for Better CQUPT.
type Store struct {
	db *sql.DB
}

func Open(filePath string) (*Store, error) {
	if filePath == "" {
		filePath = ":memory:"
	} else if filePath != ":memory:" {
		if err := os.MkdirAll(filepath.Dir(filePath), 0o755); err != nil {
			return nil, err
		}
	}

	dsn := filePath
	if filePath != ":memory:" {
		dsn = filePath + "?_pragma=busy_timeout(5000)&_pragma=journal_mode(WAL)&_pragma=foreign_keys(ON)"
	}
	db, err := sql.Open("sqlite", dsn)
	if err != nil {
		return nil, err
	}
	// SQLite handles concurrent writers best with a single connection pool writer.
	db.SetMaxOpenConns(1)

	if _, err := db.Exec(`PRAGMA foreign_keys = ON;`); err != nil {
		_ = db.Close()
		return nil, err
	}

	s := &Store{db: db}
	if err := s.migrate(); err != nil {
		_ = db.Close()
		return nil, err
	}
	_, _ = s.PruneExpiredMessages()
	return s, nil
}

func (s *Store) Close() error {
	return s.db.Close()
}

func (s *Store) migrate() error {
	schema := `
CREATE TABLE IF NOT EXISTS users (
	id TEXT PRIMARY KEY,
	oidc_sub TEXT NOT NULL UNIQUE,
	username TEXT NOT NULL,
	username_custom INTEGER NOT NULL DEFAULT 0,
	email TEXT NOT NULL DEFAULT '',
	student_no TEXT UNIQUE,
	unify_id TEXT UNIQUE,
	banned INTEGER NOT NULL DEFAULT 0,
	ban_reason TEXT NOT NULL DEFAULT '',
	created_at TEXT NOT NULL,
	updated_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS sessions (
	token_hash TEXT PRIMARY KEY,
	user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	created_at TEXT NOT NULL,
	expires_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_sessions_user ON sessions(user_id);

CREATE TABLE IF NOT EXISTS todos (
	id TEXT PRIMARY KEY,
	user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	week INTEGER NOT NULL,
	day INTEGER NOT NULL,
	periods_json TEXT NOT NULL,
	date TEXT NOT NULL,
	start_time TEXT NOT NULL,
	end_time TEXT NOT NULL,
	title TEXT NOT NULL,
	note TEXT NOT NULL DEFAULT '',
	created_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_todos_user ON todos(user_id);

CREATE TABLE IF NOT EXISTS friend_requests (
	id TEXT PRIMARY KEY,
	from_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	to_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	note TEXT NOT NULL DEFAULT '',
	status TEXT NOT NULL DEFAULT 'pending',
	created_at TEXT NOT NULL,
	updated_at TEXT NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_freq_to ON friend_requests(to_user_id, status);
CREATE INDEX IF NOT EXISTS idx_freq_from ON friend_requests(from_user_id, status);

CREATE TABLE IF NOT EXISTS friendships (
	user_a TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	user_b TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	created_at TEXT NOT NULL,
	PRIMARY KEY (user_a, user_b)
);

CREATE TABLE IF NOT EXISTS messages (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	from_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	to_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	content TEXT NOT NULL,
	created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_messages_pair ON messages(from_user_id, to_user_id, created_at);
CREATE INDEX IF NOT EXISTS idx_messages_created ON messages(created_at);

CREATE TABLE IF NOT EXISTS user_blocks (
	blocker_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	blocked_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	created_at TEXT NOT NULL,
	PRIMARY KEY (blocker_id, blocked_id)
);

CREATE TABLE IF NOT EXISTS groups (
	id TEXT PRIMARY KEY,
	name TEXT NOT NULL,
	owner_user_id TEXT NOT NULL DEFAULT '',
	owner_unify_id TEXT NOT NULL DEFAULT '',
	is_all_group INTEGER NOT NULL DEFAULT 0,
	all_muted INTEGER NOT NULL DEFAULT 0,
	created_at TEXT NOT NULL
);

CREATE TABLE IF NOT EXISTS group_members (
	group_id TEXT NOT NULL REFERENCES groups(id) ON DELETE CASCADE,
	user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	role TEXT NOT NULL DEFAULT 'member',
	joined_at TEXT NOT NULL,
	PRIMARY KEY (group_id, user_id)
);
CREATE INDEX IF NOT EXISTS idx_group_members_user ON group_members(user_id);

CREATE TABLE IF NOT EXISTS group_messages (
	id INTEGER PRIMARY KEY AUTOINCREMENT,
	group_id TEXT NOT NULL,
	from_user_id TEXT NOT NULL REFERENCES users(id) ON DELETE CASCADE,
	content TEXT NOT NULL,
	created_at INTEGER NOT NULL
);
CREATE INDEX IF NOT EXISTS idx_group_messages_group_id ON group_messages(group_id, id);
CREATE INDEX IF NOT EXISTS idx_group_messages_created ON group_messages(created_at);
`
	_, err := s.db.Exec(schema)
	if err != nil {
		return err
	}
	if err := s.ensureSystemUser(); err != nil {
		return err
	}
	return s.ensureAllGroup()
}

// ensureSystemUser guarantees the built-in "系统提醒" account (id="1") exists
// and is friended with every existing user.
func (s *Store) ensureSystemUser() error {
	now := time.Now().UTC().Format(time.RFC3339)
	if _, err := s.db.Exec(
		`INSERT OR IGNORE INTO users (id, oidc_sub, username, username_custom, email, banned, ban_reason, created_at, updated_at)
		 VALUES (?, ?, ?, 1, '', 0, '', ?, ?)`,
		SystemUserID, SystemUserOIDCSub, SystemUserName, now, now,
	); err != nil {
		return err
	}
	// Ensure all existing users have a friendship with SystemUserID.
	rows, err := s.db.Query(`SELECT id FROM users WHERE id != ?`, SystemUserID)
	if err != nil {
		return err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err == nil {
			ids = append(ids, id)
		}
	}
	rows.Close()
	for _, id := range ids {
		a, b := canonicalPair(SystemUserID, id)
		_, _ = s.db.Exec(`INSERT OR IGNORE INTO friendships (user_a, user_b, created_at) VALUES (?, ?, ?)`, a, b, now)
	}
	return nil
}

func RandomHex(nBytes int) string {
	buf := make([]byte, nBytes)
	_, _ = rand.Read(buf)
	return hex.EncodeToString(buf)
}

func HashToken(token string) string {
	sum := sha256.Sum256([]byte(token))
	return hex.EncodeToString(sum[:])
}

func nullStr(s string) sql.NullString {
	if s == "" {
		return sql.NullString{Valid: false}
	}
	return sql.NullString{String: s, Valid: true}
}

func scanUser(scanner interface{ Scan(...any) error }) (User, error) {
	var u User
	var customInt, bannedInt int
	var studentNo, unifyID sql.NullString
	var createdStr, updatedStr string
	err := scanner.Scan(
		&u.ID, &u.OIDCSub, &u.Username, &customInt, &u.Email,
		&studentNo, &unifyID, &bannedInt, &u.BanReason, &createdStr, &updatedStr,
	)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return User{}, ErrNotFound
		}
		return User{}, err
	}
	u.UsernameCustom = customInt != 0
	u.Banned = bannedInt != 0
	if studentNo.Valid {
		u.StudentNo = studentNo.String
	}
	if unifyID.Valid {
		u.UnifyID = unifyID.String
	}
	u.CreatedAt, _ = time.Parse(time.RFC3339, createdStr)
	u.UpdatedAt, _ = time.Parse(time.RFC3339, updatedStr)
	return u, nil
}

const userColumns = `id, oidc_sub, username, username_custom, email, student_no, unify_id, banned, ban_reason, created_at, updated_at`

func (s *Store) UpsertOIDCUser(sub, username, email string) (User, bool, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	existing, err := scanUser(s.db.QueryRow(`SELECT `+userColumns+` FROM users WHERE oidc_sub = ?`, sub))
	if err == nil {
		nextName := existing.Username
		if !existing.UsernameCustom && username != "" {
			nextName = username
		}
		nextEmail := existing.Email
		if email != "" {
			nextEmail = email
		}
		_, err = s.db.Exec(
			`UPDATE users SET username = ?, email = ?, updated_at = ? WHERE id = ?`,
			nextName, nextEmail, now, existing.ID,
		)
		if err != nil {
			return User{}, false, err
		}
		u, err := s.GetUser(existing.ID)
		return u, false, err
	}
	if !errors.Is(err, ErrNotFound) {
		return User{}, false, err
	}

	if username == "" {
		username = "风梨用户"
	}
	id := "u_" + RandomHex(12)
	_, err = s.db.Exec(
		`INSERT INTO users (id, oidc_sub, username, username_custom, email, banned, ban_reason, created_at, updated_at) VALUES (?, ?, ?, 0, ?, 0, '', ?, ?)`,
		id, sub, username, email, now, now,
	)
	if err != nil {
		return User{}, false, err
	}
	// Automatically add built-in "系统提醒" (id="1") as a friend for every new user.
	a, b := canonicalPair(SystemUserID, id)
	_, _ = s.db.Exec(`INSERT OR IGNORE INTO friendships (user_a, user_b, created_at) VALUES (?, ?, ?)`, a, b, now)
	_ = s.ensureUserInAllGroup(id, "")
	u, err := s.GetUser(id)
	return u, true, err
}

func (s *Store) GetUser(userID string) (User, error) {
	return scanUser(s.db.QueryRow(`SELECT `+userColumns+` FROM users WHERE id = ?`, userID))
}

func (s *Store) FindUserBySchoolQuery(query string) (User, error) {
	query = strings.TrimSpace(query)
	if query == "" {
		return User{}, ErrNotFound
	}
	return scanUser(s.db.QueryRow(
		`SELECT `+userColumns+` FROM users WHERE student_no = ? OR unify_id = ? LIMIT 1`,
		query, query,
	))
}

func (s *Store) BindSchoolAccount(userID, studentNo, unifyID string) (User, error) {
	// Strictly enforce 1-to-1 binding: one studentNo and one unifyId can only
	// belong to one 风梨通行证 user.
	var conflictID string
	err := s.db.QueryRow(
		`SELECT id FROM users WHERE (student_no = ? OR unify_id = ?) AND id != ? LIMIT 1`,
		studentNo, unifyID, userID,
	).Scan(&conflictID)
	if err == nil && conflictID != "" {
		return User{}, ErrAlreadyBound
	}
	if err != nil && !errors.Is(err, sql.ErrNoRows) {
		return User{}, err
	}

	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.Exec(
		`UPDATE users SET student_no = ?, unify_id = ?, updated_at = ? WHERE id = ?`,
		nullStr(studentNo), nullStr(unifyID), now, userID,
	)
	if err != nil {
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			return User{}, ErrAlreadyBound
		}
		return User{}, err
	}
	affected, _ := res.RowsAffected()
	if affected == 0 {
		return User{}, ErrNotFound
	}
	_ = s.ensureUserInAllGroup(userID, unifyID)
	return s.GetUser(userID)
}

func (s *Store) UpdateUsername(userID, username string) (User, error) {
	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.Exec(
		`UPDATE users SET username = ?, username_custom = 1, updated_at = ? WHERE id = ?`,
		username, now, userID,
	)
	if err != nil {
		return User{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return User{}, ErrNotFound
	}
	return s.GetUser(userID)
}

func (s *Store) AdminUpdateUser(userID, username, email, studentNo, unifyID string) (User, error) {
	if studentNo != "" || unifyID != "" {
		var conflictID string
		err := s.db.QueryRow(
			`SELECT id FROM users WHERE ((? != '' AND student_no = ?) OR (? != '' AND unify_id = ?)) AND id != ? LIMIT 1`,
			studentNo, studentNo, unifyID, unifyID, userID,
		).Scan(&conflictID)
		if err == nil && conflictID != "" {
			return User{}, ErrAlreadyBound
		}
		if err != nil && !errors.Is(err, sql.ErrNoRows) {
			return User{}, err
		}
	}

	now := time.Now().UTC().Format(time.RFC3339)
	res, err := s.db.Exec(
		`UPDATE users SET username = ?, username_custom = 1, email = ?, student_no = ?, unify_id = ?, updated_at = ? WHERE id = ?`,
		username, email, nullStr(studentNo), nullStr(unifyID), now, userID,
	)
	if err != nil {
		if strings.Contains(strings.ToLower(err.Error()), "unique") {
			return User{}, ErrAlreadyBound
		}
		return User{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return User{}, ErrNotFound
	}
	return s.GetUser(userID)
}

func (s *Store) SetUserBanned(userID string, banned bool, reason string) (User, error) {
	if userID == SystemUserID {
		return User{}, ErrSystemProtected
	}
	now := time.Now().UTC().Format(time.RFC3339)
	flag := 0
	if banned {
		flag = 1
	} else {
		reason = ""
	}
	res, err := s.db.Exec(
		`UPDATE users SET banned = ?, ban_reason = ?, updated_at = ? WHERE id = ?`,
		flag, strings.TrimSpace(reason), now, userID,
	)
	if err != nil {
		return User{}, err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return User{}, ErrNotFound
	}
	if banned {
		_, _ = s.db.Exec(`DELETE FROM sessions WHERE user_id = ?`, userID)
	}
	return s.GetUser(userID)
}

func (s *Store) DeleteUser(userID string) error {
	if userID == SystemUserID {
		return ErrSystemProtected
	}
	res, err := s.db.Exec(`DELETE FROM users WHERE id = ?`, userID)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

func (s *Store) CreateSession(userID string, ttl time.Duration) (string, Session, error) {
	now := time.Now().UTC()
	_, _ = s.db.Exec(`DELETE FROM sessions WHERE expires_at < ?`, now.Format(time.RFC3339))

	rawToken := "bcq_" + RandomHex(24)
	hash := HashToken(rawToken)
	exp := now.Add(ttl)
	_, err := s.db.Exec(
		`INSERT INTO sessions (token_hash, user_id, created_at, expires_at) VALUES (?, ?, ?, ?)`,
		hash, userID, now.Format(time.RFC3339), exp.Format(time.RFC3339),
	)
	if err != nil {
		return "", Session{}, err
	}
	return rawToken, Session{TokenHash: hash, UserID: userID, CreatedAt: now, ExpiresAt: exp}, nil
}

func (s *Store) GetUserByToken(rawToken string) (User, error) {
	if rawToken == "" {
		return User{}, ErrNotFound
	}
	hash := HashToken(rawToken)
	now := time.Now().UTC().Format(time.RFC3339)
	return scanUser(s.db.QueryRow(
		`SELECT `+userColumns+` FROM users WHERE id = (
			SELECT user_id FROM sessions WHERE token_hash = ? AND expires_at >= ?
		)`,
		hash, now,
	))
}

func (s *Store) RevokeSession(rawToken string) error {
	if rawToken == "" {
		return nil
	}
	_, err := s.db.Exec(`DELETE FROM sessions WHERE token_hash = ?`, HashToken(rawToken))
	return err
}

// --- Todos ---

func (s *Store) ListTodos(userID string) ([]Todo, error) {
	rows, err := s.db.Query(
		`SELECT id, user_id, week, day, periods_json, date, start_time, end_time, title, note, created_at
		 FROM todos WHERE user_id = ? ORDER BY date ASC, start_time ASC`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()
	return scanTodos(rows)
}

func scanTodos(rows *sql.Rows) ([]Todo, error) {
	out := make([]Todo, 0)
	for rows.Next() {
		var t Todo
		var periodsJSON string
		if err := rows.Scan(&t.ID, &t.UserID, &t.Week, &t.Day, &periodsJSON, &t.Date, &t.StartTime, &t.EndTime, &t.Title, &t.Note, &t.CreatedAt); err != nil {
			return nil, err
		}
		_ = json.Unmarshal([]byte(periodsJSON), &t.Periods)
		out = append(out, t)
	}
	return out, rows.Err()
}

func (s *Store) AddTodo(userID string, todo Todo) (Todo, error) {
	if todo.ID == "" {
		todo.ID = "todo_" + RandomHex(8)
	}
	if todo.CreatedAt == "" {
		todo.CreatedAt = time.Now().UTC().Format(time.RFC3339)
	}
	periodsBytes, _ := json.Marshal(todo.Periods)
	_, err := s.db.Exec(
		`INSERT INTO todos (id, user_id, week, day, periods_json, date, start_time, end_time, title, note, created_at)
		 VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)`,
		todo.ID, userID, todo.Week, todo.Day, string(periodsBytes), todo.Date, todo.StartTime, todo.EndTime, todo.Title, todo.Note, todo.CreatedAt,
	)
	if err != nil {
		return Todo{}, err
	}
	todo.UserID = userID
	return todo, nil
}

func (s *Store) DeleteTodo(userID, todoID string) (bool, error) {
	res, err := s.db.Exec(`DELETE FROM todos WHERE id = ? AND user_id = ?`, todoID, userID)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

// --- Blocks ---

func (s *Store) BlockUser(blockerID, blockedID string) error {
	if blockerID == blockedID {
		return ErrCannotAddSelf
	}
	if blockedID == SystemUserID {
		return ErrSystemProtected
	}
	now := time.Now().UTC().Format(time.RFC3339)
	if _, err := s.db.Exec(
		`INSERT OR IGNORE INTO user_blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, ?)`,
		blockerID, blockedID, now,
	); err != nil {
		return err
	}
	// Remove friendship and reject pending requests between them.
	a, b := canonicalPair(blockerID, blockedID)
	_, _ = s.db.Exec(`DELETE FROM friendships WHERE user_a = ? AND user_b = ?`, a, b)
	_, _ = s.db.Exec(
		`UPDATE friend_requests SET status = 'rejected', updated_at = ? WHERE status = 'pending' AND ((from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?))`,
		now, blockerID, blockedID, blockedID, blockerID,
	)
	return nil
}

func (s *Store) UnblockUser(blockerID, blockedID string) error {
	_, err := s.db.Exec(`DELETE FROM user_blocks WHERE blocker_id = ? AND blocked_id = ?`, blockerID, blockedID)
	return err
}

func (s *Store) IsBlockedBetween(userA, userB string) (bool, error) {
	var exists int
	err := s.db.QueryRow(
		`SELECT 1 FROM user_blocks WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?) LIMIT 1`,
		userA, userB, userB, userA,
	).Scan(&exists)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

// --- Friends ---

func canonicalPair(a, b string) (string, string) {
	if a < b {
		return a, b
	}
	return b, a
}

func (s *Store) AreFriends(userA, userB string) (bool, error) {
	a, b := canonicalPair(userA, userB)
	var exists int
	err := s.db.QueryRow(`SELECT 1 FROM friendships WHERE user_a = ? AND user_b = ?`, a, b).Scan(&exists)
	if errors.Is(err, sql.ErrNoRows) {
		return false, nil
	}
	return err == nil, err
}

func (s *Store) CreateFriendRequest(fromUserID, targetQuery, targetUserID, note string) (FriendRequest, error) {
	var target User
	var err error
	if targetUserID != "" {
		target, err = s.GetUser(targetUserID)
	} else {
		target, err = s.FindUserBySchoolQuery(targetQuery)
	}
	if err != nil {
		return FriendRequest{}, err
	}
	if target.ID == fromUserID {
		return FriendRequest{}, ErrCannotAddSelf
	}
	if target.Banned {
		return FriendRequest{}, ErrUserBanned
	}
	if blocked, err := s.IsBlockedBetween(fromUserID, target.ID); err != nil {
		return FriendRequest{}, err
	} else if blocked {
		return FriendRequest{}, ErrBlocked
	}
	friends, err := s.AreFriends(fromUserID, target.ID)
	if err != nil {
		return FriendRequest{}, err
	}
	if friends {
		return FriendRequest{}, ErrAlreadyFriends
	}

	// Check if there's already a pending request in either direction.
	var existingID string
	err = s.db.QueryRow(
		`SELECT id FROM friend_requests WHERE ((from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?)) AND status = 'pending' LIMIT 1`,
		fromUserID, target.ID, target.ID, fromUserID,
	).Scan(&existingID)
	if err == nil && existingID != "" {
		return FriendRequest{}, ErrRequestPending
	}

	now := time.Now().UTC().Format(time.RFC3339)
	req := FriendRequest{
		ID:          "fr_" + RandomHex(8),
		FromUserID:  fromUserID,
		ToUserID:    target.ID,
		ToUsername:  target.Username,
		ToStudent:   target.StudentNo,
		Note:        strings.TrimSpace(note),
		Status:      "pending",
		CreatedAt:   now,
	}
	_, err = s.db.Exec(
		`INSERT INTO friend_requests (id, from_user_id, to_user_id, note, status, created_at, updated_at) VALUES (?, ?, ?, ?, 'pending', ?, ?)`,
		req.ID, req.FromUserID, req.ToUserID, req.Note, now, now,
	)
	return req, err
}

func (s *Store) RespondFriendRequest(userID, requestID string, accept bool) (FriendRequest, error) {
	var fr FriendRequest
	err := s.db.QueryRow(
		`SELECT id, from_user_id, to_user_id, note, status, created_at FROM friend_requests WHERE id = ?`,
		requestID,
	).Scan(&fr.ID, &fr.FromUserID, &fr.ToUserID, &fr.Note, &fr.Status, &fr.CreatedAt)
	if err != nil {
		if errors.Is(err, sql.ErrNoRows) {
			return FriendRequest{}, ErrNotFound
		}
		return FriendRequest{}, err
	}
	if fr.ToUserID != userID || fr.Status != "pending" {
		return FriendRequest{}, ErrNotFound
	}

	nextStatus := "rejected"
	if accept {
		nextStatus = "accepted"
	}
	now := time.Now().UTC().Format(time.RFC3339)
	_, err = s.db.Exec(`UPDATE friend_requests SET status = ?, updated_at = ? WHERE id = ?`, nextStatus, now, requestID)
	if err != nil {
		return FriendRequest{}, err
	}
	fr.Status = nextStatus

	if accept {
		a, b := canonicalPair(fr.FromUserID, fr.ToUserID)
		_, err = s.db.Exec(`INSERT OR IGNORE INTO friendships (user_a, user_b, created_at) VALUES (?, ?, ?)`, a, b, now)
		if err != nil {
			return FriendRequest{}, err
		}
	}
	return fr, nil
}

func (s *Store) ListFriendsAndRequests(userID string) ([]FriendInfo, []FriendInfo, []FriendRequest, []FriendRequest, error) {
	_, _ = s.PruneExpiredMessages()

	rows, err := s.db.Query(`
		SELECT u.id, u.username, COALESCE(u.student_no, ''), COALESCE(u.unify_id, ''), f.created_at
		FROM friendships f
		JOIN users u ON (u.id = CASE WHEN f.user_a = ? THEN f.user_b ELSE f.user_a END)
		WHERE (f.user_a = ? OR f.user_b = ?) AND u.banned = 0
		ORDER BY CASE WHEN u.id = ? THEN 0 ELSE 1 END, f.created_at DESC
	`, userID, userID, userID, SystemUserID)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	friends := make([]FriendInfo, 0)
	friendSet := make(map[string]bool)
	for rows.Next() {
		var fi FriendInfo
		if err := rows.Scan(&fi.UserID, &fi.Username, &fi.StudentNo, &fi.UnifyID, &fi.Since); err != nil {
			rows.Close()
			return nil, nil, nil, nil, err
		}
		friendSet[fi.UserID] = true
		friends = append(friends, fi)
	}
	rows.Close()

	// Fill last 7-day message preview per friend.
	for i := range friends {
		var content string
		var ts int64
		err := s.db.QueryRow(`
			SELECT content, created_at FROM messages
			WHERE (from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?)
			ORDER BY id DESC LIMIT 1
		`, userID, friends[i].UserID, friends[i].UserID, userID).Scan(&content, &ts)
		if err == nil {
			friends[i].LastMessage = content
			friends[i].LastMessageAt = ts
		}
	}

	// Collect non-friend temporary chat peers who exchanged messages within 7 days.
	tempRows, err := s.db.Query(`
		SELECT DISTINCT CASE WHEN m.from_user_id = ? THEN m.to_user_id ELSE m.from_user_id END AS peer_id
		FROM messages m
		WHERE m.from_user_id = ? OR m.to_user_id = ?
	`, userID, userID, userID)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	var tempPeerIDs []string
	for tempRows.Next() {
		var pid string
		if err := tempRows.Scan(&pid); err == nil && pid != userID && !friendSet[pid] {
			tempPeerIDs = append(tempPeerIDs, pid)
		}
	}
	tempRows.Close()

	tempChats := make([]FriendInfo, 0)
	for _, pid := range tempPeerIDs {
		if blocked, _ := s.IsBlockedBetween(userID, pid); blocked {
			continue
		}
		peer, err := s.GetUser(pid)
		if err != nil || peer.Banned {
			continue
		}
		fi := FriendInfo{
			UserID:    peer.ID,
			Username:  peer.Username,
			StudentNo: peer.StudentNo,
			UnifyID:   peer.UnifyID,
			IsTemp:    true,
		}
		var content string
		var ts int64
		if err := s.db.QueryRow(`
			SELECT content, created_at FROM messages
			WHERE (from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?)
			ORDER BY id DESC LIMIT 1
		`, userID, pid, pid, userID).Scan(&content, &ts); err == nil {
			fi.LastMessage = content
			fi.LastMessageAt = ts
		}
		tempChats = append(tempChats, fi)
	}

	inRows, err := s.db.Query(`
		SELECT fr.id, fr.from_user_id, u.username, COALESCE(u.student_no, ''), fr.to_user_id, fr.note, fr.status, fr.created_at
		FROM friend_requests fr JOIN users u ON fr.from_user_id = u.id
		WHERE fr.to_user_id = ? AND fr.status = 'pending' AND u.banned = 0
		ORDER BY fr.created_at DESC
	`, userID)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	incoming := make([]FriendRequest, 0)
	for inRows.Next() {
		var fr FriendRequest
		if err := inRows.Scan(&fr.ID, &fr.FromUserID, &fr.FromUsername, &fr.FromStudent, &fr.ToUserID, &fr.Note, &fr.Status, &fr.CreatedAt); err != nil {
			inRows.Close()
			return nil, nil, nil, nil, err
		}
		incoming = append(incoming, fr)
	}
	inRows.Close()

	outRows, err := s.db.Query(`
		SELECT fr.id, fr.from_user_id, fr.to_user_id, u.username, COALESCE(u.student_no, ''), fr.note, fr.status, fr.created_at
		FROM friend_requests fr JOIN users u ON fr.to_user_id = u.id
		WHERE fr.from_user_id = ? AND fr.status = 'pending'
		ORDER BY fr.created_at DESC
	`, userID)
	if err != nil {
		return nil, nil, nil, nil, err
	}
	outgoing := make([]FriendRequest, 0)
	for outRows.Next() {
		var fr FriendRequest
		if err := outRows.Scan(&fr.ID, &fr.FromUserID, &fr.ToUserID, &fr.ToUsername, &fr.ToStudent, &fr.Note, &fr.Status, &fr.CreatedAt); err != nil {
			outRows.Close()
			return nil, nil, nil, nil, err
		}
		outgoing = append(outgoing, fr)
	}
	outRows.Close()

	return friends, tempChats, incoming, outgoing, nil
}

func (s *Store) RemoveFriend(userA, userB string) error {
	if userA == SystemUserID || userB == SystemUserID {
		return ErrSystemProtected
	}
	a, b := canonicalPair(userA, userB)
	res, err := s.db.Exec(`DELETE FROM friendships WHERE user_a = ? AND user_b = ?`, a, b)
	if err != nil {
		return err
	}
	if n, _ := res.RowsAffected(); n == 0 {
		return ErrNotFound
	}
	return nil
}

// --- Messages (7-day retention on server) ---

func (s *Store) PruneExpiredMessages() (int64, error) {
	cutoff := time.Now().UTC().Add(-MessageRetention).UnixMilli()
	res, err := s.db.Exec(`DELETE FROM messages WHERE created_at < ?`, cutoff)
	if err != nil {
		return 0, err
	}
	n1, _ := res.RowsAffected()
	res2, err := s.db.Exec(`DELETE FROM group_messages WHERE created_at < ?`, cutoff)
	if err != nil {
		return n1, err
	}
	n2, _ := res2.RowsAffected()
	return n1 + n2, nil
}

func (s *Store) SendMessage(fromUserID, toUserID, content string) (Message, error) {
	if fromUserID == toUserID {
		return Message{}, ErrCannotAddSelf
	}
	peer, err := s.GetUser(toUserID)
	if err != nil {
		return Message{}, err
	}
	if peer.Banned {
		return Message{}, ErrUserBanned
	}
	if blocked, err := s.IsBlockedBetween(fromUserID, toUserID); err != nil {
		return Message{}, err
	} else if blocked {
		return Message{}, ErrBlocked
	}

	friends, err := s.AreFriends(fromUserID, toUserID)
	if err != nil {
		return Message{}, err
	}
	if !friends {
		// Temporary message rule: before the recipient replies at least once,
		// the sender may only send 1 message.
		var mySent, peerReplied int
		_ = s.db.QueryRow(`SELECT COUNT(*) FROM messages WHERE from_user_id = ? AND to_user_id = ?`, fromUserID, toUserID).Scan(&mySent)
		_ = s.db.QueryRow(`SELECT COUNT(*) FROM messages WHERE from_user_id = ? AND to_user_id = ?`, toUserID, fromUserID).Scan(&peerReplied)
		if peerReplied == 0 && mySent >= 1 {
			return Message{}, ErrTempMsgLimit
		}
	}

	nowMs := time.Now().UTC().UnixMilli()
	res, err := s.db.Exec(
		`INSERT INTO messages (from_user_id, to_user_id, content, created_at) VALUES (?, ?, ?, ?)`,
		fromUserID, toUserID, content, nowMs,
	)
	if err != nil {
		return Message{}, err
	}
	id, _ := res.LastInsertId()
	return Message{
		ID:         id,
		FromUserID: fromUserID,
		ToUserID:   toUserID,
		Content:    content,
		CreatedAt:  nowMs,
	}, nil
}

// ListFreeCandidates returns all active bound users (excluding self, system,
// blocked users, and users with a todo in the given slot) for "没课约".
func (s *Store) ListFreeCandidates(myUserID string, week, day, period int, date string) ([]FreePeer, error) {
	rows, err := s.db.Query(`
		SELECT u.id, u.username, u.student_no
		FROM users u
		WHERE u.id != ? AND u.id != ? AND u.banned = 0
		  AND u.student_no IS NOT NULL AND u.student_no != ''
		  AND NOT EXISTS (
		    SELECT 1 FROM user_blocks b
		    WHERE (b.blocker_id = ? AND b.blocked_id = u.id) OR (b.blocker_id = u.id AND b.blocked_id = ?)
		  )
		ORDER BY u.username ASC
	`, myUserID, SystemUserID, myUserID, myUserID)
	if err != nil {
		return nil, err
	}
	candidates := make([]FreePeer, 0)
	for rows.Next() {
		var fp FreePeer
		if err := rows.Scan(&fp.UserID, &fp.Username, &fp.StudentNo); err != nil {
			rows.Close()
			return nil, err
		}
		candidates = append(candidates, fp)
	}
	rows.Close()

	// Filter out users who have a todo covering (week, day, period) or same date + period.
	out := make([]FreePeer, 0, len(candidates))
	for _, c := range candidates {
		busyTodo := false
		tRows, err := s.db.Query(
			`SELECT periods_json FROM todos WHERE user_id = ? AND ((week = ? AND day = ?) OR (? != '' AND date = ?))`,
			c.UserID, week, day, date, date,
		)
		if err == nil {
			for tRows.Next() {
				var pJSON string
				if err := tRows.Scan(&pJSON); err == nil {
					var periods []int
					if json.Unmarshal([]byte(pJSON), &periods) == nil {
						for _, p := range periods {
							if p == period {
								busyTodo = true
								break
							}
						}
					}
				}
				if busyTodo {
					break
				}
			}
			tRows.Close()
		}
		if busyTodo {
			continue
		}
		c.IsFriend, _ = s.AreFriends(myUserID, c.UserID)
		out = append(out, c)
	}
	return out, nil
}

func (s *Store) ListMessages(userID, peerID string, afterID int64) ([]Message, error) {
	_, _ = s.PruneExpiredMessages()
	cutoff := time.Now().UTC().Add(-MessageRetention).UnixMilli()
	rows, err := s.db.Query(`
		SELECT id, from_user_id, to_user_id, content, created_at
		FROM messages
		WHERE created_at >= ? AND id > ?
		  AND ((from_user_id = ? AND to_user_id = ?) OR (from_user_id = ? AND to_user_id = ?))
		ORDER BY id ASC
		LIMIT 500
	`, cutoff, afterID, userID, peerID, peerID, userID)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]Message, 0)
	for rows.Next() {
		var m Message
		if err := rows.Scan(&m.ID, &m.FromUserID, &m.ToUserID, &m.Content, &m.CreatedAt); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

func (s *Store) DeleteMessage(id int64) (bool, error) {
	res, err := s.db.Exec(`DELETE FROM messages WHERE id = ?`, id)
	if err != nil {
		return false, err
	}
	n, _ := res.RowsAffected()
	return n > 0, nil
}

// BroadcastFromSystem sends a message from the built-in "系统提醒" account (id="1")
// to every active (non-banned) user in a single transaction.
func (s *Store) BroadcastFromSystem(content string) (int, error) {
	if err := s.ensureSystemUser(); err != nil {
		return 0, err
	}
	rows, err := s.db.Query(`SELECT id FROM users WHERE id != ? AND banned = 0`, SystemUserID)
	if err != nil {
		return 0, err
	}
	var recipients []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err == nil {
			recipients = append(recipients, id)
		}
	}
	rows.Close()
	if len(recipients) == 0 {
		return 0, nil
	}

	tx, err := s.db.Begin()
	if err != nil {
		return 0, err
	}
	defer func() { _ = tx.Rollback() }()

	nowMs := time.Now().UTC().UnixMilli()
	stmt, err := tx.Prepare(`INSERT INTO messages (from_user_id, to_user_id, content, created_at) VALUES (?, ?, ?, ?)`)
	if err != nil {
		return 0, err
	}
	defer stmt.Close()

	for _, uid := range recipients {
		if _, err := stmt.Exec(SystemUserID, uid, content, nowMs); err != nil {
			return 0, err
		}
	}
	if err := tx.Commit(); err != nil {
		return 0, err
	}
	return len(recipients), nil
}

// --- Admin Overview ---

func (s *Store) AdminOverview() (AdminOverview, error) {
	_, _ = s.PruneExpiredMessages()
	var ov AdminOverview

	uRows, err := s.db.Query(`SELECT ` + userColumns + ` FROM users ORDER BY created_at DESC`)
	if err != nil {
		return ov, err
	}
	ov.Users = make([]User, 0)
	for uRows.Next() {
		u, err := scanUser(uRows)
		if err != nil {
			uRows.Close()
			return ov, err
		}
		ov.Users = append(ov.Users, u)
	}
	uRows.Close()

	tRows, err := s.db.Query(`SELECT id, user_id, week, day, periods_json, date, start_time, end_time, title, note, created_at FROM todos ORDER BY created_at DESC LIMIT 500`)
	if err != nil {
		return ov, err
	}
	ov.Todos, err = scanTodos(tRows)
	tRows.Close()
	if err != nil {
		return ov, err
	}

	fRows, err := s.db.Query(`SELECT user_a, user_b, created_at FROM friendships ORDER BY created_at DESC`)
	if err != nil {
		return ov, err
	}
	ov.Friendships = make([]AdminFriendship, 0)
	for fRows.Next() {
		var f AdminFriendship
		if err := fRows.Scan(&f.UserA, &f.UserB, &f.CreatedAt); err != nil {
			fRows.Close()
			return ov, err
		}
		ov.Friendships = append(ov.Friendships, f)
	}
	fRows.Close()

	frRows, err := s.db.Query(`SELECT id, from_user_id, to_user_id, note, status, created_at FROM friend_requests ORDER BY created_at DESC LIMIT 300`)
	if err != nil {
		return ov, err
	}
	ov.FriendRequests = make([]FriendRequest, 0)
	for frRows.Next() {
		var fr FriendRequest
		if err := frRows.Scan(&fr.ID, &fr.FromUserID, &fr.ToUserID, &fr.Note, &fr.Status, &fr.CreatedAt); err != nil {
			frRows.Close()
			return ov, err
		}
		ov.FriendRequests = append(ov.FriendRequests, fr)
	}
	frRows.Close()

	mRows, err := s.db.Query(`SELECT id, from_user_id, to_user_id, content, created_at FROM messages ORDER BY id DESC LIMIT 500`)
	if err != nil {
		return ov, err
	}
	ov.Messages = make([]Message, 0)
	for mRows.Next() {
		var m Message
		if err := mRows.Scan(&m.ID, &m.FromUserID, &m.ToUserID, &m.Content, &m.CreatedAt); err != nil {
			mRows.Close()
			return ov, err
		}
		ov.Messages = append(ov.Messages, m)
	}
	mRows.Close()

	now := time.Now().UTC().Format(time.RFC3339)
	_ = s.db.QueryRow(`SELECT COUNT(*) FROM sessions WHERE expires_at >= ?`, now).Scan(&ov.ActiveSessions)

	return ov, nil
}

// --- Generic Group Chat (with built-in All-Members Group) ---

func (s *Store) ensureAllGroup() error {
	now := time.Now().UTC().Format(time.RFC3339)
	if _, err := s.db.Exec(
		`INSERT OR IGNORE INTO groups (id, name, owner_user_id, owner_unify_id, is_all_group, all_muted, created_at)
		 VALUES (?, ?, '', ?, 1, 0, ?)`,
		AllGroupID, AllGroupName, AllGroupOwnerUnifyID, now,
	); err != nil {
		return err
	}
	// Ensure all existing non-system users are members of the all-members group.
	rows, err := s.db.Query(`SELECT id, COALESCE(unify_id, '') FROM users WHERE id != ?`, SystemUserID)
	if err != nil {
		return err
	}
	type pair struct{ id, unify string }
	var users []pair
	for rows.Next() {
		var p pair
		if err := rows.Scan(&p.id, &p.unify); err == nil {
			users = append(users, p)
		}
	}
	rows.Close()
	for _, u := range users {
		_ = s.ensureUserInAllGroup(u.id, u.unify)
	}
	return nil
}

func (s *Store) ensureUserInAllGroup(userID, unifyID string) error {
	if userID == "" || userID == SystemUserID {
		return nil
	}
	now := time.Now().UTC().Format(time.RFC3339)
	role := GroupRoleMember
	if unifyID == AllGroupOwnerUnifyID {
		role = GroupRoleOwner
	}
	if _, err := s.db.Exec(
		`INSERT OR IGNORE INTO group_members (group_id, user_id, role, joined_at) VALUES (?, ?, ?, ?)`,
		AllGroupID, userID, role, now,
	); err != nil {
		return err
	}
	if unifyID == AllGroupOwnerUnifyID {
		_, _ = s.db.Exec(`UPDATE groups SET owner_user_id = ?, owner_unify_id = ? WHERE id = ?`, userID, AllGroupOwnerUnifyID, AllGroupID)
		_, _ = s.db.Exec(`UPDATE group_members SET role = ? WHERE group_id = ? AND user_id = ?`, GroupRoleOwner, AllGroupID, userID)
	}
	return nil
}

func (s *Store) getMemberRole(groupID, userID string) (string, error) {
	var role string
	err := s.db.QueryRow(
		`SELECT role FROM group_members WHERE group_id = ? AND user_id = ?`,
		groupID, userID,
	).Scan(&role)
	if errors.Is(err, sql.ErrNoRows) {
		return "", ErrForbidden
	}
	if err != nil {
		return "", err
	}
	return role, nil
}

func (s *Store) GetGroupInfoForUser(groupID, userID string) (GroupInfo, error) {
	if groupID == AllGroupID {
		if u, err := s.GetUser(userID); err == nil {
			_ = s.ensureUserInAllGroup(u.ID, u.UnifyID)
		}
	}
	var info GroupInfo
	var isAllInt, mutedInt int
	err := s.db.QueryRow(
		`SELECT id, name, owner_user_id, owner_unify_id, is_all_group, all_muted
		 FROM groups WHERE id = ?`,
		groupID,
	).Scan(&info.ID, &info.Name, &info.OwnerUserID, &info.OwnerUnifyID, &isAllInt, &mutedInt)
	if errors.Is(err, sql.ErrNoRows) {
		return GroupInfo{}, ErrNotFound
	}
	if err != nil {
		return GroupInfo{}, err
	}
	info.IsAllGroup = isAllInt == 1
	info.AllMuted = mutedInt == 1

	role, err := s.getMemberRole(groupID, userID)
	if err != nil {
		return GroupInfo{}, err
	}
	info.MyRole = role
	info.CanLeave = !info.IsAllGroup && role != GroupRoleOwner

	if info.OwnerUserID != "" {
		_ = s.db.QueryRow(`SELECT username FROM users WHERE id = ?`, info.OwnerUserID).Scan(&info.OwnerUsername)
	} else if info.OwnerUnifyID != "" {
		var oid, oname string
		if err := s.db.QueryRow(`SELECT id, username FROM users WHERE unify_id = ? LIMIT 1`, info.OwnerUnifyID).Scan(&oid, &oname); err == nil {
			info.OwnerUserID = oid
			info.OwnerUsername = oname
		}
	}

	_ = s.db.QueryRow(
		`SELECT COUNT(*) FROM group_members gm JOIN users u ON u.id = gm.user_id WHERE gm.group_id = ? AND u.banned = 0`,
		groupID,
	).Scan(&info.MemberCount)

	cutoff := time.Now().UTC().Add(-MessageRetention).UnixMilli()
	var lastMsg, lastSender string
	var lastAt int64
	if err := s.db.QueryRow(
		`SELECT gm.content, u.username, gm.created_at
		 FROM group_messages gm
		 JOIN users u ON u.id = gm.from_user_id
		 WHERE gm.group_id = ? AND gm.created_at >= ?
		 ORDER BY gm.id DESC LIMIT 1`,
		groupID, cutoff,
	).Scan(&lastMsg, &lastSender, &lastAt); err == nil {
		info.LastMessage = lastMsg
		info.LastSender = lastSender
		info.LastMessageAt = lastAt
	}
	return info, nil
}

func (s *Store) ListUserGroups(userID string) ([]GroupInfo, error) {
	if u, err := s.GetUser(userID); err == nil {
		_ = s.ensureUserInAllGroup(u.ID, u.UnifyID)
	}
	rows, err := s.db.Query(
		`SELECT g.id FROM groups g
		 JOIN group_members gm ON gm.group_id = g.id
		 WHERE gm.user_id = ?
		 ORDER BY g.is_all_group DESC, g.created_at ASC`,
		userID,
	)
	if err != nil {
		return nil, err
	}
	var ids []string
	for rows.Next() {
		var id string
		if err := rows.Scan(&id); err == nil {
			ids = append(ids, id)
		}
	}
	rows.Close()

	out := make([]GroupInfo, 0, len(ids))
	for _, id := range ids {
		info, err := s.GetGroupInfoForUser(id, userID)
		if err == nil {
			out = append(out, info)
		}
	}
	return out, nil
}

func (s *Store) ListGroupMembers(groupID, requesterID string) ([]GroupMember, error) {
	if groupID == AllGroupID {
		if u, err := s.GetUser(requesterID); err == nil {
			_ = s.ensureUserInAllGroup(u.ID, u.UnifyID)
		}
	}
	if _, err := s.getMemberRole(groupID, requesterID); err != nil {
		return nil, err
	}
	rows, err := s.db.Query(
		`SELECT u.id, u.username, COALESCE(u.student_no, ''), COALESCE(u.unify_id, ''), gm.role, gm.joined_at
		 FROM group_members gm
		 JOIN users u ON u.id = gm.user_id
		 WHERE gm.group_id = ? AND u.banned = 0
		 ORDER BY
		   CASE gm.role WHEN 'owner' THEN 0 WHEN 'admin' THEN 1 ELSE 2 END ASC,
		   gm.joined_at ASC`,
		groupID,
	)
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]GroupMember, 0)
	for rows.Next() {
		var m GroupMember
		if err := rows.Scan(&m.UserID, &m.Username, &m.StudentNo, &m.UnifyID, &m.Role, &m.JoinedAt); err != nil {
			return nil, err
		}
		out = append(out, m)
	}
	return out, rows.Err()
}

func (s *Store) SetGroupAdmin(groupID, requesterID, targetUserID string, isAdmin bool) (GroupMember, error) {
	reqRole, err := s.getMemberRole(groupID, requesterID)
	if err != nil {
		return GroupMember{}, err
	}
	if reqRole != GroupRoleOwner {
		return GroupMember{}, ErrForbidden
	}
	targetRole, err := s.getMemberRole(groupID, targetUserID)
	if err != nil {
		return GroupMember{}, ErrNotFound
	}
	if targetRole == GroupRoleOwner {
		return GroupMember{}, ErrForbidden
	}
	nextRole := GroupRoleMember
	if isAdmin {
		nextRole = GroupRoleAdmin
	}
	if _, err := s.db.Exec(
		`UPDATE group_members SET role = ? WHERE group_id = ? AND user_id = ?`,
		nextRole, groupID, targetUserID,
	); err != nil {
		return GroupMember{}, err
	}
	var m GroupMember
	err = s.db.QueryRow(
		`SELECT u.id, u.username, COALESCE(u.student_no, ''), COALESCE(u.unify_id, ''), gm.role, gm.joined_at
		 FROM group_members gm
		 JOIN users u ON u.id = gm.user_id
		 WHERE gm.group_id = ? AND gm.user_id = ?`,
		groupID, targetUserID,
	).Scan(&m.UserID, &m.Username, &m.StudentNo, &m.UnifyID, &m.Role, &m.JoinedAt)
	return m, err
}

func (s *Store) SetGroupAllMuted(groupID, requesterID string, allMuted bool) (GroupInfo, error) {
	reqRole, err := s.getMemberRole(groupID, requesterID)
	if err != nil {
		return GroupInfo{}, err
	}
	if reqRole != GroupRoleOwner && reqRole != GroupRoleAdmin {
		return GroupInfo{}, ErrForbidden
	}
	v := 0
	if allMuted {
		v = 1
	}
	if _, err := s.db.Exec(`UPDATE groups SET all_muted = ? WHERE id = ?`, v, groupID); err != nil {
		return GroupInfo{}, err
	}
	return s.GetGroupInfoForUser(groupID, requesterID)
}

func (s *Store) LeaveGroup(groupID, userID string) error {
	info, err := s.GetGroupInfoForUser(groupID, userID)
	if err != nil {
		return err
	}
	if info.IsAllGroup || info.MyRole == GroupRoleOwner {
		return ErrCannotLeaveGroup
	}
	_, err = s.db.Exec(`DELETE FROM group_members WHERE group_id = ? AND user_id = ?`, groupID, userID)
	return err
}

func (s *Store) ListGroupMessages(groupID, requesterID string, afterID int64, limit int) ([]GroupMessage, error) {
	if groupID == AllGroupID {
		if u, err := s.GetUser(requesterID); err == nil {
			_ = s.ensureUserInAllGroup(u.ID, u.UnifyID)
		}
	}
	if _, err := s.getMemberRole(groupID, requesterID); err != nil {
		return nil, err
	}
	if limit <= 0 || limit > 200 {
		limit = 100
	}
	cutoff := time.Now().UTC().Add(-MessageRetention).UnixMilli()

	var rows *sql.Rows
	var err error
	if afterID > 0 {
		rows, err = s.db.Query(
			`SELECT gm.id, gm.group_id, gm.from_user_id, u.username, COALESCE(u.unify_id, ''),
			        COALESCE(m.role, 'member'), gm.content, gm.created_at
			 FROM group_messages gm
			 JOIN users u ON u.id = gm.from_user_id
			 LEFT JOIN group_members m ON m.group_id = gm.group_id AND m.user_id = gm.from_user_id
			 WHERE gm.group_id = ? AND gm.id > ? AND gm.created_at >= ?
			 ORDER BY gm.id ASC LIMIT ?`,
			groupID, afterID, cutoff, limit,
		)
	} else {
		rows, err = s.db.Query(
			`SELECT id, group_id, from_user_id, username, unify_id, role, content, created_at FROM (
				SELECT gm.id, gm.group_id, gm.from_user_id, u.username, COALESCE(u.unify_id, '') AS unify_id,
				       COALESCE(m.role, 'member') AS role, gm.content, gm.created_at
				FROM group_messages gm
				JOIN users u ON u.id = gm.from_user_id
				LEFT JOIN group_members m ON m.group_id = gm.group_id AND m.user_id = gm.from_user_id
				WHERE gm.group_id = ? AND gm.created_at >= ?
				ORDER BY gm.id DESC LIMIT ?
			 ) ORDER BY id ASC`,
			groupID, cutoff, limit,
		)
	}
	if err != nil {
		return nil, err
	}
	defer rows.Close()

	out := make([]GroupMessage, 0)
	for rows.Next() {
		var m GroupMessage
		if err := rows.Scan(&m.ID, &m.GroupID, &m.FromUserID, &m.FromName, &m.FromUnifyID, &m.FromRole, &m.Content, &m.CreatedAt); err != nil {
			return nil, err
		}
		m.IsOwner = m.FromRole == GroupRoleOwner
		out = append(out, m)
	}
	return out, rows.Err()
}

func (s *Store) SendGroupMessage(groupID, fromUserID, content string) (GroupMessage, error) {
	sender, err := s.GetUser(fromUserID)
	if err != nil {
		return GroupMessage{}, err
	}
	if sender.Banned {
		return GroupMessage{}, ErrUserBanned
	}
	info, err := s.GetGroupInfoForUser(groupID, fromUserID)
	if err != nil {
		return GroupMessage{}, err
	}
	if info.AllMuted && info.MyRole != GroupRoleOwner && info.MyRole != GroupRoleAdmin {
		return GroupMessage{}, ErrGroupMuted
	}
	nowMs := time.Now().UTC().UnixMilli()
	res, err := s.db.Exec(
		`INSERT INTO group_messages (group_id, from_user_id, content, created_at) VALUES (?, ?, ?, ?)`,
		groupID, fromUserID, content, nowMs,
	)
	if err != nil {
		return GroupMessage{}, err
	}
	id, err := res.LastInsertId()
	if err != nil {
		return GroupMessage{}, err
	}
	return GroupMessage{
		ID:          id,
		GroupID:     groupID,
		FromUserID:  sender.ID,
		FromName:    sender.Username,
		FromUnifyID: sender.UnifyID,
		FromRole:    info.MyRole,
		IsOwner:     info.MyRole == GroupRoleOwner,
		Content:     content,
		CreatedAt:   nowMs,
	}, nil
}

func (s *Store) DeleteGroupMessage(groupID string, msgID int64, requesterUserID string) error {
	reqRole, err := s.getMemberRole(groupID, requesterUserID)
	if err != nil {
		return err
	}
	var authorID, authorRole string
	var createdAt int64
	err = s.db.QueryRow(
		`SELECT gm.from_user_id, COALESCE(m.role, 'member'), gm.created_at
		 FROM group_messages gm
		 LEFT JOIN group_members m ON m.group_id = gm.group_id AND m.user_id = gm.from_user_id
		 WHERE gm.id = ? AND gm.group_id = ?`,
		msgID, groupID,
	).Scan(&authorID, &authorRole, &createdAt)
	if errors.Is(err, sql.ErrNoRows) {
		return ErrNotFound
	}
	if err != nil {
		return err
	}

	switch reqRole {
	case GroupRoleOwner:
		// Owner can delete any message at any time.
	case GroupRoleAdmin:
		// Admin can delete any non-owner message at any time.
		if authorRole == GroupRoleOwner && authorID != requesterUserID {
			return ErrForbidden
		}
	default:
		// Regular member can only delete their own message within 2 minutes.
		if authorID != requesterUserID {
			return ErrForbidden
		}
		if time.Now().UTC().UnixMilli()-createdAt > UserDeleteWindow.Milliseconds() {
			return ErrRecallExpired
		}
	}

	_, err = s.db.Exec(`DELETE FROM group_messages WHERE id = ? AND group_id = ?`, msgID, groupID)
	return err
}
