// Command relay — релей совместной прослушки Discbox.
//
// Почему релей: раньше хост поднимал HTTP-сервер у себя и гость шёл на его
// IP:порт, поэтому сеанс работал только в одной локальной сети или через VPN.
// Здесь хост сам выкладывает состояние и байты трека, а гость читает их с этого
// адреса — нужен только код приглашения.
//
// Протокол (совпадает по полям с прежним /sync мода):
//
//	POST /state?code=CODE                    JSON состояния от хоста, ответ {"listeners": N}
//	POST /audio?code=CODE&provider=P&id=I    тело — MP3, ответ {"bytes": N}
//	GET  /sync?code=CODE                     состояние сеанса
//	GET  /audio?code=CODE&provider=P&id=I    MP3 текущего трека
//	POST /end?code=CODE                      хост закрыл сеанс
//	GET  /health                             проверка живости
//
// Сеанс живёт, пока хост присылает /state (раз в секунду). Без обновлений
// дольше roomTTL комната и её файл удаляются.
//
// Сборка под хостинг (там нет компиляторов, нужен статический бинарник):
//
//	GOOS=linux GOARCH=amd64 CGO_ENABLED=0 go build -trimpath -ldflags="-s -w" -o relay .
package main

import (
	"encoding/json"
	"io"
	"log"
	"net"
	"net/http"
	"os"
	"path/filepath"
	"strconv"
	"strings"
	"sync"
	"time"
)

const (
	// Сколько хост может молчать, прежде чем сеанс считается брошенным.
	roomTTL = 60 * time.Second
	// Слушатель считается активным столько после последнего запроса.
	listenerTTL = 12 * time.Second
	// Больше одного запроса не примет прокси хостинга (лимит 12 МБ на загрузку).
	maxAudio = 12 << 20
	// Состояние — это сотни байт; всё, что больше, приходит не от мода.
	maxState = 64 << 10
	codeLen  = 6
)

// track — трек в том же виде, в каком его понимает клиент мода.
type track struct {
	ProviderID string `json:"providerId"`
	ID         string `json:"id"`
	AlbumID    string `json:"albumId"`
	Title      string `json:"title"`
	Artists    string `json:"artists"`
	DurationMS int64  `json:"durationMs"`
	ArtworkURL string `json:"artworkUrl"`
}

// playback — состояние плеера хоста.
type playback struct {
	Host     string  `json:"host"`
	Version  string  `json:"version"`
	Playing  bool    `json:"playing"`
	Position float64 `json:"position"`
	Track    *track  `json:"track"`
}

// syncBody — ответ /sync: состояние плюс счётчик слушателей.
type syncBody struct {
	playback
	Listeners int `json:"listeners"`
}

type room struct {
	code      string
	state     playback
	audioPath string
	audioKey  string
	updated   time.Time
	listeners map[string]time.Time
}

// seeListener запоминает, что гость только что опрашивал сеанс.
func (r *room) seeListener(ip string) {
	now := time.Now()
	for address, seen := range r.listeners {
		if now.Sub(seen) > listenerTTL {
			delete(r.listeners, address)
		}
	}
	r.listeners[ip] = now
}

func (r *room) listenerCount() int {
	now := time.Now()
	count := 0
	for _, seen := range r.listeners {
		if now.Sub(seen) <= listenerTTL {
			count++
		}
	}
	return count
}

// dropAudio удаляет файл трека: сеанс закрыт или трек сменился.
func (r *room) dropAudio() {
	if r.audioPath == "" {
		return
	}
	if err := os.Remove(r.audioPath); err != nil && !os.IsNotExist(err) {
		log.Printf("discbox-relay: файл %s не удалился: %v", r.audioPath, err)
	}
	r.audioPath = ""
	r.audioKey = ""
}

type server struct {
	mu    sync.Mutex
	rooms map[string]*room
	dir   string
}

func main() {
	listen := envOr("LISTEN", "10.200.1.2")
	port := envOr("PORT", "8610")
	dir := envOr("ROOMS", "rooms")
	if err := os.MkdirAll(dir, 0o755); err != nil {
		log.Fatalf("discbox-relay: каталог %s не создался: %v", dir, err)
	}

	s := &server{rooms: map[string]*room{}, dir: dir}
	go s.sweep()

	httpServer := &http.Server{
		Addr:              net.JoinHostPort(listen, port),
		Handler:           s.routes(),
		ReadHeaderTimeout: 10 * time.Second,
	}
	log.Printf("discbox-relay: слушаю http://%s", httpServer.Addr)
	log.Fatal(httpServer.ListenAndServe())
}

func (s *server) routes() http.Handler {
	mux := http.NewServeMux()
	mux.HandleFunc("/health", s.health)
	mux.HandleFunc("/sync", s.sync)
	mux.HandleFunc("/state", s.state)
	mux.HandleFunc("/audio", s.audio)
	mux.HandleFunc("/end", s.end)
	return mux
}

// sweep убирает комнаты, чей хост перестал присылать состояние.
func (s *server) sweep() {
	for range time.Tick(15 * time.Second) {
		s.mu.Lock()
		for code, r := range s.rooms {
			if time.Since(r.updated) > roomTTL {
				r.dropAudio()
				delete(s.rooms, code)
			}
		}
		s.mu.Unlock()
	}
}

// lookup находит комнату, попутно убирая просроченную; create — открыть новую.
func (s *server) lookup(code string, create bool) (*room, bool) {
	s.mu.Lock()
	defer s.mu.Unlock()
	r, ok := s.rooms[code]
	if ok && time.Since(r.updated) > roomTTL {
		r.dropAudio()
		delete(s.rooms, code)
		ok = false
	}
	if !ok && create {
		r = &room{code: code, listeners: map[string]time.Time{}, updated: time.Now()}
		s.rooms[code] = r
		return r, true
	}
	return r, ok
}

// ------------------------------------------------------------------ обработчики

func (s *server) health(w http.ResponseWriter, r *http.Request) {
	s.mu.Lock()
	live := len(s.rooms)
	s.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "rooms": live})
}

func (s *server) sync(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodGet {
		writeText(w, http.StatusMethodNotAllowed, "use GET")
		return
	}
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	s.mu.Lock()
	room, ok := s.rooms[code]
	if !ok || time.Since(room.updated) > roomTTL {
		s.mu.Unlock()
		writeText(w, http.StatusNotFound, "no session")
		return
	}
	room.seeListener(clientIP(r))
	body := syncBody{playback: room.state, Listeners: room.listenerCount()}
	s.mu.Unlock()
	writeJSON(w, http.StatusOK, body)
}

func (s *server) state(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeText(w, http.StatusMethodNotAllowed, "use POST")
		return
	}
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, maxState+1))
	if err != nil {
		writeText(w, http.StatusBadRequest, "cannot read body")
		return
	}
	if len(body) > maxState {
		writeText(w, http.StatusRequestEntityTooLarge, "state too large")
		return
	}
	var incoming playback
	if err := json.Unmarshal(body, &incoming); err != nil {
		writeText(w, http.StatusBadRequest, "bad json")
		return
	}
	incoming.Host = truncate(incoming.Host, 48)
	incoming.Version = truncate(incoming.Version, 32)

	room, _ := s.lookup(code, true)
	s.mu.Lock()
	room.state = incoming
	room.updated = time.Now()
	listeners := room.listenerCount()
	s.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{"listeners": listeners})
}

func (s *server) audio(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodPost:
		s.putAudio(w, r)
	case http.MethodGet:
		s.getAudio(w, r)
	default:
		writeText(w, http.StatusMethodNotAllowed, "use GET or POST")
	}
}

// putAudio принимает байты трека от хоста: пишем во временный файл и
// переименовываем, чтобы гость никогда не скачал половину трека.
func (s *server) putAudio(w http.ResponseWriter, r *http.Request) {
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	query := r.URL.Query()
	provider, id := query.Get("provider"), query.Get("id")
	if provider == "" || id == "" {
		writeText(w, http.StatusBadRequest, "need provider and id")
		return
	}
	if r.ContentLength > maxAudio {
		writeText(w, http.StatusRequestEntityTooLarge, "audio too large")
		return
	}

	temp, err := os.CreateTemp(s.dir, code+".*.part")
	if err != nil {
		writeText(w, http.StatusInternalServerError, "cannot store audio")
		return
	}
	written, copyErr := io.Copy(temp, io.LimitReader(r.Body, maxAudio+1))
	closeErr := temp.Close()
	if copyErr != nil || closeErr != nil {
		os.Remove(temp.Name())
		writeText(w, http.StatusInternalServerError, "cannot store audio")
		return
	}
	if written > maxAudio {
		os.Remove(temp.Name())
		writeText(w, http.StatusRequestEntityTooLarge, "audio too large")
		return
	}
	if written == 0 {
		os.Remove(temp.Name())
		writeText(w, http.StatusBadRequest, "empty audio")
		return
	}

	target := filepath.Join(s.dir, code+".mp3")
	if err := os.Rename(temp.Name(), target); err != nil {
		os.Remove(temp.Name())
		writeText(w, http.StatusInternalServerError, "cannot store audio")
		return
	}

	room, _ := s.lookup(code, true)
	s.mu.Lock()
	room.audioPath = target
	room.audioKey = provider + "-" + id
	room.updated = time.Now()
	s.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{"bytes": written})
}

// getAudio отдаёт гостю текущий трек; если хост уже переключил трек — 409.
func (s *server) getAudio(w http.ResponseWriter, r *http.Request) {
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	query := r.URL.Query()
	wanted := query.Get("provider") + "-" + query.Get("id")

	s.mu.Lock()
	room, ok := s.rooms[code]
	if !ok || time.Since(room.updated) > roomTTL || room.audioPath == "" {
		s.mu.Unlock()
		writeText(w, http.StatusNotFound, "no audio")
		return
	}
	if wanted != room.audioKey {
		s.mu.Unlock()
		writeText(w, http.StatusConflict, "track changed")
		return
	}
	path := room.audioPath
	room.seeListener(clientIP(r))
	s.mu.Unlock()

	file, err := os.Open(path)
	if err != nil {
		writeText(w, http.StatusNotFound, "no audio")
		return
	}
	defer file.Close()
	info, err := file.Stat()
	if err != nil {
		writeText(w, http.StatusNotFound, "no audio")
		return
	}
	w.Header().Set("Content-Type", "audio/mpeg")
	w.Header().Set("Content-Length", strconv.FormatInt(info.Size(), 10))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(http.StatusOK)
	if _, err := io.Copy(w, file); err != nil {
		log.Printf("discbox-relay: трек %s не доехал до гостя: %v", code, err)
	}
}

func (s *server) end(w http.ResponseWriter, r *http.Request) {
	if r.Method != http.MethodPost {
		writeText(w, http.StatusMethodNotAllowed, "use POST")
		return
	}
	code := codeOf(r)
	if validCode(code) {
		s.mu.Lock()
		if room, ok := s.rooms[code]; ok {
			room.dropAudio()
			delete(s.rooms, code)
		}
		s.mu.Unlock()
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// ------------------------------------------------------------------ утилиты

func codeOf(r *http.Request) string {
	return strings.ToUpper(strings.TrimSpace(r.URL.Query().Get("code")))
}

func validCode(code string) bool {
	if len(code) != codeLen {
		return false
	}
	for _, symbol := range code {
		if symbol < 'A' || symbol > 'Z' {
			if symbol < '0' || symbol > '9' {
				return false
			}
		}
	}
	return true
}

func clientIP(r *http.Request) string {
	host, _, err := net.SplitHostPort(r.RemoteAddr)
	if err != nil {
		return r.RemoteAddr
	}
	return host
}

func truncate(value string, limit int) string {
	if len(value) <= limit {
		return value
	}
	return value[:limit]
}

func writeJSON(w http.ResponseWriter, status int, body any) {
	payload, err := json.Marshal(body)
	if err != nil {
		writeText(w, http.StatusInternalServerError, "cannot encode json")
		return
	}
	w.Header().Set("Content-Type", "application/json; charset=utf-8")
	w.Header().Set("Content-Length", strconv.Itoa(len(payload)))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	if _, err := w.Write(payload); err != nil {
		log.Printf("discbox-relay: ответ не ушёл: %v", err)
	}
}

func writeText(w http.ResponseWriter, status int, text string) {
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	w.Header().Set("Content-Length", strconv.Itoa(len(text)))
	w.WriteHeader(status)
	if _, err := io.WriteString(w, text); err != nil {
		log.Printf("discbox-relay: ответ не ушёл: %v", err)
	}
}

func envOr(name, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		return value
	}
	return fallback
}
