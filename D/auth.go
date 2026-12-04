package main

import (
	"crypto/hmac"
	"crypto/rand"
	"crypto/sha256"
	"crypto/subtle"
	"encoding/base64"
	"encoding/hex"
	"fmt"
	"strconv"
	"strings"
	"sync"
	"unicode"
	"time"
)

// pbkdf2SHA256 标准 PBKDF2-HMAC-SHA256，避免引入额外依赖。
func pbkdf2SHA256(password, salt []byte, iter, keyLen int) []byte {
	h := sha256.New()
	hashLen := sha256.Size
	numBlocks := (keyLen + hashLen - 1) / hashLen
	var buf [4]byte
	dk := make([]byte, 0, numBlocks*hashLen)
	u := make([]byte, hashLen)
	for block := 1; block <= numBlocks; block++ {
		h.Reset()
		h.Write(password)
		h.Write(salt)
		buf[0] = byte(block >> 24)
		buf[1] = byte(block >> 16)
		buf[2] = byte(block >> 8)
		buf[3] = byte(block)
		h.Write(buf[:])
		u = h.Sum(u[:0])
		t := make([]byte, hashLen)
		copy(t, u)
		for n := 2; n <= iter; n++ {
			h.Reset()
			h.Write(u)
			u = h.Sum(u[:0])
			for i := range t {
				t[i] ^= u[i]
			}
		}
		dk = append(dk, t...)
	}
	return dk[:keyLen]
}

func hashPassword(pw, salt string) string {
	return hex.EncodeToString(pbkdf2SHA256([]byte(pw), []byte(salt), 60000, 32))
}

func checkPassword(u User, pw string) bool {
	got := hashPassword(pw, u.Salt)
	return subtle.ConstantTimeCompare([]byte(got), []byte(u.Hash)) == 1
}

// ---------- 无状态 Token：base64(payload).hex(hmac) ----------

type tokenInfo struct {
	UserID   string
	Version  int
	ExpireAt time.Time
}

func (s *Store) signToken(userID string, version, days int) (string, time.Time) {
	exp := time.Now().Add(time.Duration(days) * 24 * time.Hour)
	var raw [8]byte
	_, _ = rand.Read(raw[:])
	payload := fmt.Sprintf("%s|%d|%s|%d", userID, exp.Unix(), hex.EncodeToString(raw[:]), version)
	enc := base64.RawURLEncoding.EncodeToString([]byte(payload))
	var secret string
	s.Read(func(db *DB) { secret = db.Secret })
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(enc))
	sig := hex.EncodeToString(mac.Sum(nil)[:16])
	return enc + "." + sig, exp
}

func (s *Store) verifyToken(token string) (tokenInfo, bool) {
	parts := strings.Split(token, ".")
	if len(parts) != 2 {
		return tokenInfo{}, false
	}
	var secret string
	s.Read(func(db *DB) { secret = db.Secret })
	mac := hmac.New(sha256.New, []byte(secret))
	mac.Write([]byte(parts[0]))
	want := hex.EncodeToString(mac.Sum(nil)[:16])
	if subtle.ConstantTimeCompare([]byte(want), []byte(parts[1])) != 1 {
		return tokenInfo{}, false
	}
	raw, err := base64.RawURLEncoding.DecodeString(parts[0])
	if err != nil {
		return tokenInfo{}, false
	}
	segs := strings.Split(string(raw), "|")
	if len(segs) != 4 {
		return tokenInfo{}, false
	}
	expUnix, err := strconv.ParseInt(segs[1], 10, 64)
	if err != nil {
		return tokenInfo{}, false
	}
	exp := time.Unix(expUnix, 0)
	if time.Now().After(exp) {
		return tokenInfo{}, false
	}
	ver, err := strconv.Atoi(segs[3])
	if err != nil {
		return tokenInfo{}, false
	}
	return tokenInfo{UserID: segs[0], Version: ver, ExpireAt: exp}, true
}

// ---------- 登录失败限流 ----------

type throttleEntry struct {
	fails int
	until time.Time
	seen  time.Time
}

type throttle struct {
	mu sync.Mutex
	m  map[string]*throttleEntry
}

func newThrottle() *throttle {
	return &throttle{m: map[string]*throttleEntry{}}
}

// allow 返回剩余等待时间；0 表示允许尝试。
func (t *throttle) allow(key string) time.Duration {
	t.mu.Lock()
	defer t.mu.Unlock()
	now := time.Now()
	e, ok := t.m[key]
	if !ok {
		return 0
	}
	if now.Before(e.until) {
		return e.until.Sub(now)
	}
	return 0
}

func (t *throttle) fail(key string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	now := time.Now()
	e, ok := t.m[key]
	if !ok || now.Sub(e.seen) > 10*time.Minute {
		e = &throttleEntry{}
		t.m[key] = e
	}
	e.fails++
	e.seen = now
	if e.fails >= 8 {
		e.until = now.Add(60 * time.Second)
		e.fails = 0
	}
	if len(t.m) > 2000 {
		for k, v := range t.m {
			if now.Sub(v.seen) > time.Hour {
				delete(t.m, k)
			}
		}
	}
}

func (t *throttle) reset(key string) {
	t.mu.Lock()
	defer t.mu.Unlock()
	delete(t.m, key)
}

// validPassword 新密码策略：8-64 位，至少一个字母 + 一个数字。
func validPassword(pw string) bool {
	if len(pw) < 8 || len(pw) > 64 {
		return false
	}
	hasLetter, hasDigit := false, false
	for _, r := range pw {
		if unicode.IsLetter(r) {
			hasLetter = true
		}
		if unicode.IsDigit(r) {
			hasDigit = true
		}
	}
	return hasLetter && hasDigit
}

// validUsername 用户名只允许字母、数字、下划线、短横线，2-32 位。
func validUsername(s string) bool {
	if len(s) < 2 || len(s) > 32 {
		return false
	}
	for _, r := range s {
		ok := r == '_' || r == '-' ||
			(r >= 'a' && r <= 'z') || (r >= 'A' && r <= 'Z') || (r >= '0' && r <= '9')
		if !ok {
			return false
		}
	}
	return true
}