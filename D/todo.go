package main

import (
	"errors"
	"net/http"
	"sort"
	"strings"
	"time"
)

// Todo 账号交接待办：某个团队在某个日期前需要若干个号。
type Todo struct {
	ID          string `json:"id"`
	Team        string `json:"team"`
	Count       int    `json:"count"`
	NeedDate    string `json:"needDate"` // YYYY-MM-DD
	Note        string `json:"note"`
	Status      string `json:"status"` // pending / done
	CreatedAt   string `json:"createdAt"`
	CreatedBy   string `json:"createdBy"`
	CompletedAt string `json:"completedAt"`
	CompletedBy string `json:"completedBy"`
}

func (s *Store) ListTodos() []Todo {
	s.mu.RLock()
	defer s.mu.RUnlock()
	out := make([]Todo, len(s.db.Todos))
	copy(out, s.db.Todos)
	sort.SliceStable(out, func(i, j int) bool {
		di, dj := out[i].Status == "done", out[j].Status == "done"
		if di != dj {
			return !di // 未完成在前
		}
		if out[i].NeedDate != out[j].NeedDate {
			return out[i].NeedDate < out[j].NeedDate
		}
		return out[i].CreatedAt > out[j].CreatedAt
	})
	return out
}

func (s *Store) CreateTodo(team string, count int, needDate, note, user string) (Todo, error) {
	var out Todo
	err := s.Write(func(db *DB) error {
		t := Todo{
			ID:        s.nextID(db, "td"),
			Team:      team,
			Count:     count,
			NeedDate:  needDate,
			Note:      note,
			Status:    "pending",
			CreatedAt: now(),
			CreatedBy: user,
		}
		db.Todos = append(db.Todos, t)
		out = t
		return nil
	})
	return out, err
}

func (s *Store) SetTodoStatus(id, status, user string) (Todo, error) {
	var out Todo
	err := s.Write(func(db *DB) error {
		for i := range db.Todos {
			if db.Todos[i].ID != id {
				continue
			}
			db.Todos[i].Status = status
			if status == "done" {
				db.Todos[i].CompletedAt = now()
				db.Todos[i].CompletedBy = user
			} else {
				db.Todos[i].CompletedAt = ""
				db.Todos[i].CompletedBy = ""
			}
			out = db.Todos[i]
			return nil
		}
		return errors.New("待办不存在")
	})
	return out, err
}

func (s *Store) DeleteTodo(id string) error {
	return s.Write(func(db *DB) error {
		out := make([]Todo, 0, len(db.Todos))
		found := false
		for _, t := range db.Todos {
			if t.ID == id {
				found = true
				continue
			}
			out = append(out, t)
		}
		if !found {
			return errors.New("待办不存在")
		}
		db.Todos = out
		return nil
	})
}

func (a *App) handleTodos(w http.ResponseWriter, r *http.Request) {
	okResp(w, map[string]any{"todos": a.store.ListTodos()})
}

func (a *App) handleCreateTodo(w http.ResponseWriter, r *http.Request) {
	var req struct {
		Team     string `json:"team"`
		Count    int    `json:"count"`
		NeedDate string `json:"needDate"`
		Note     string `json:"note"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	team := strings.TrimSpace(req.Team)
	date := strings.TrimSpace(req.NeedDate)
	note := strings.TrimSpace(req.Note)
	if team == "" {
		errResp(w, http.StatusBadRequest, 2002, "请选择团队")
		return
	}
	if len([]rune(team)) > 40 {
		errResp(w, http.StatusBadRequest, 2002, "团队名过长")
		return
	}
	if req.Count < 1 || req.Count > 999 {
		errResp(w, http.StatusBadRequest, 2002, "需要号的个数需为 1-999")
		return
	}
	if _, err := time.Parse("2006-01-02", date); err != nil {
		errResp(w, http.StatusBadRequest, 2002, "请选择需要日期")
		return
	}
	if len([]rune(note)) > 200 {
		errResp(w, http.StatusBadRequest, 2002, "备注过长")
		return
	}
	t, err := a.store.CreateTodo(team, req.Count, date, note, currentUser(r).Username)
	if err != nil {
		errResp(w, http.StatusInternalServerError, 9000, err.Error())
		return
	}
	logf("新增账号交接待办：%s × %d 个，日期 %s", team, req.Count, date)
	okResp(w, t)
}

func (a *App) handleUpdateTodo(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	var req struct {
		Status string `json:"status"`
	}
	if err := decodeJSON(w, r, &req); err != nil {
		errResp(w, http.StatusBadRequest, 2002, err.Error())
		return
	}
	status := strings.TrimSpace(req.Status)
	if status != "pending" && status != "done" {
		errResp(w, http.StatusBadRequest, 2002, "状态不合法")
		return
	}
	t, err := a.store.SetTodoStatus(id, status, currentUser(r).Username)
	if err != nil {
		errResp(w, http.StatusBadRequest, 2003, err.Error())
		return
	}
	if status == "done" {
		logf("完成账号交接待办：%s × %d 个", t.Team, t.Count)
	}
	okResp(w, t)
}

func (a *App) handleDeleteTodo(w http.ResponseWriter, r *http.Request) {
	if err := a.store.DeleteTodo(r.PathValue("id")); err != nil {
		errResp(w, http.StatusBadRequest, 2003, err.Error())
		return
	}
	okResp(w, nil)
}
