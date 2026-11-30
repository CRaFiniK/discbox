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
//	POST /request?code=CODE                  заявка гостя {"name","track"}, ответ {"id": N}
//	GET  /request?code=CODE                  заявки, которые хост ещё не разобрал
//	DELETE /request?code=CODE&id=N           хост убрал заявку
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
	// Заявка — трек и имя гостя: десяток килобайт ей не нужен.
	maxRequest = 8 << 10
	// Больше двадцати заявок хост всё равно не разберёт.
	maxRequests = 20
	codeLen     = 6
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

// request — просьба гостя включить трек: транспортом управляет хост, гость
// может только предложить, а хост решает.
type request struct {
	ID    int    `json:"id"`
	Name  string `json:"name"`
	Track track  `json:"track"`
}

// requestsBody — ответ GET /request: заявки в порядке поступления.
type requestsBody struct {
	Requests []request `json:"requests"`
}

// room — сеанс одного хоста. Поля меняются только под server.mu.
type room struct {
	code      string
	state     playback
	audioPath string
	audioKey  string
	updated   time.Time
	listeners map[string]time.Time
	// заявки гостей: живут вместе с комнатой и убираются по одной
	requests    []request
	nextRequest int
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
		// Больше трека (12 МБ) за раз не приходит: два минуты покрывают
		// медленный канал и не дают зависшему соединению держать слот вечно.
		ReadTimeout:    2 * time.Minute,
		WriteTimeout:   2 * time.Minute,
		IdleTimeout:    2 * time.Minute,
		MaxHeaderBytes: 16 << 10,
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
	mux.HandleFunc("/request", s.request)
	return mux
}

// use находит комнату по коду (create — открывает новую) и выполняет над ней fn,
// не отпуская блокировку: иначе уборщик успел бы убрать комнату между поиском и
// изменением полей, и запись ушла бы в осиротевшую структуру.
//
// Возвращает false, если комнаты нет и создавать её не просили; в этом случае
// fn не вызывается.
func (s *server) use(code string, create bool, fn func(*room)) bool {
	s.mu.Lock()
	defer s.mu.Unlock()
	r := s.rooms[code]
	if r != nil && time.Since(r.updated) > roomTTL {
		r.dropAudio()
		delete(s.rooms, code)
		r = nil
	}
	if r == nil {
		if !create {
			return false
		}
		r = &room{code: code, listeners: map[string]time.Time{}, updated: time.Now()}
		s.rooms[code] = r
	}
	fn(r)
	return true
}

// drop закрывает сеанс: комната и файл трека удаляются сразу.
func (s *server) drop(code string) {
	s.mu.Lock()
	defer s.mu.Unlock()
	if r := s.rooms[code]; r != nil {
		r.dropAudio()
		delete(s.rooms, code)
	}
}

// sweep убирает комнаты, чей хост перестал присылать состояние.
func (s *server) sweep() {
	ticker := time.NewTicker(15 * time.Second)
	defer ticker.Stop()
	for range ticker.C {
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

// ------------------------------------------------------------------ обработчики

func (s *server) health(w http.ResponseWriter, _ *http.Request) {
	s.mu.Lock()
	live := len(s.rooms)
	s.mu.Unlock()
	writeJSON(w, http.StatusOK, map[string]any{"ok": true, "rooms": live})
}

func (s *server) sync(w http.ResponseWriter, r *http.Request) {
	if !method(w, r, http.MethodGet) {
		return
	}
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	var body syncBody
	found := s.use(code, false, func(room *room) {
		room.seeListener(clientIP(r))
		body = syncBody{playback: room.state, Listeners: room.listenerCount()}
	})
	if !found {
		writeText(w, http.StatusNotFound, "no session")
		return
	}
	writeJSON(w, http.StatusOK, body)
}

func (s *server) state(w http.ResponseWriter, r *http.Request) {
	if !method(w, r, http.MethodPost) {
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

	var listeners int
	s.use(code, true, func(room *room) {
		room.state = incoming
		room.updated = time.Now()
		listeners = room.listenerCount()
	})
	writeJSON(w, http.StatusOK, map[string]any{"listeners": listeners})
}

func (s *server) audio(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet, http.MethodHead:
		s.getAudio(w, r)
	case http.MethodPost:
		s.putAudio(w, r)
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
	if copyErr != nil || closeErr != nil || written == 0 || written > maxAudio {
		os.Remove(temp.Name())
		switch {
		case copyErr != nil || closeErr != nil:
			writeText(w, http.StatusInternalServerError, "cannot store audio")
		case written > maxAudio:
			writeText(w, http.StatusRequestEntityTooLarge, "audio too large")
		default:
			writeText(w, http.StatusBadRequest, "empty audio")
		}
		return
	}

	target := filepath.Join(s.dir, code+".mp3")
	if err := os.Rename(temp.Name(), target); err != nil {
		os.Remove(temp.Name())
		writeText(w, http.StatusInternalServerError, "cannot store audio")
		return
	}

	// трек уже лежит на диске: комнате остаётся запомнить, что именно сейчас играет
	s.use(code, true, func(room *room) {
		room.audioPath = target
		room.audioKey = provider + "-" + id
		room.updated = time.Now()
	})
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

	status := http.StatusNotFound
	path := ""
	s.use(code, false, func(room *room) {
		switch {
		case room.audioPath == "":
			status = http.StatusNotFound
		case room.audioKey != wanted:
			status = http.StatusConflict
		default:
			room.seeListener(clientIP(r))
			path = room.audioPath
		}
	})
	if path == "" {
		if status == http.StatusConflict {
			writeText(w, status, "track changed")
		} else {
			writeText(w, status, "no audio")
		}
		return
	}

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
	w.Header().Set("Cache-Control", "no-store")
	// ServeContent сам разбирается с HEAD, Content-Type по расширению,
	// Content-Length и Range — гость качает файл целиком, но это не мешает.
	http.ServeContent(w, r, "track.mp3", info.ModTime(), file)
}

func (s *server) end(w http.ResponseWriter, r *http.Request) {
	if !method(w, r, http.MethodPost) {
		return
	}
	if code := codeOf(r); validCode(code) {
		s.drop(code)
	}
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// ------------------------------------------------------- заявки гостей

func (s *server) request(w http.ResponseWriter, r *http.Request) {
	switch r.Method {
	case http.MethodGet:
		s.listRequests(w, r)
	case http.MethodPost:
		s.addRequest(w, r)
	case http.MethodDelete:
		s.dropRequest(w, r)
	default:
		writeText(w, http.StatusMethodNotAllowed, "use GET, POST or DELETE")
	}
}

// addRequest принимает заявку гостя. Время комнаты заявка не продлевает:
// иначе гость, который просто просит трек, держал бы брошенный сеанс живым.
func (s *server) addRequest(w http.ResponseWriter, r *http.Request) {
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	body, err := io.ReadAll(io.LimitReader(r.Body, maxRequest+1))
	if err != nil {
		writeText(w, http.StatusBadRequest, "cannot read body")
		return
	}
	if len(body) > maxRequest {
		writeText(w, http.StatusRequestEntityTooLarge, "request too large")
		return
	}
	var incoming request
	if err := json.Unmarshal(body, &incoming); err != nil || incoming.Track.ID == "" {
		writeText(w, http.StatusBadRequest, "bad json")
		return
	}
	incoming.Track.ProviderID = truncate(incoming.Track.ProviderID, 32)
	incoming.Track.Title = truncate(incoming.Track.Title, 200)
	incoming.Track.Artists = truncate(incoming.Track.Artists, 200)
	incoming.Track.ArtworkURL = truncate(incoming.Track.ArtworkURL, 300)
	incoming.Name = truncate(strings.TrimSpace(incoming.Name), 48)
	if incoming.Name == "" {
		incoming.Name = "guest"
	}

	status, id := http.StatusNotFound, 0
	s.use(code, false, func(room *room) {
		for _, queued := range room.requests {
			// та же просьба от того же гостя второй раз не появляется
			if queued.Name == incoming.Name && queued.Track.ProviderID == incoming.Track.ProviderID &&
				queued.Track.ID == incoming.Track.ID {
				status, id = http.StatusOK, queued.ID
				return
			}
		}
		if len(room.requests) >= maxRequests {
			status = http.StatusTooManyRequests
			return
		}
		room.nextRequest++
		incoming.ID = room.nextRequest
		room.requests = append(room.requests, incoming)
		status, id = http.StatusOK, incoming.ID
	})
	switch status {
	case http.StatusOK:
		writeJSON(w, status, map[string]any{"id": id})
	case http.StatusTooManyRequests:
		writeText(w, status, "too many requests")
	default:
		writeText(w, status, "no session")
	}
}

// listRequests отдаёт ожидающие заявки. Отдельной авторизации у сеанса нет,
// а заявки не секрет: гость, знающий код, и так видит треки хоста.
func (s *server) listRequests(w http.ResponseWriter, r *http.Request) {
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	body := requestsBody{Requests: []request{}}
	found := s.use(code, false, func(room *room) {
		body.Requests = append(body.Requests, room.requests...)
	})
	if !found {
		writeText(w, http.StatusNotFound, "no session")
		return
	}
	writeJSON(w, http.StatusOK, body)
}

// dropRequest убирает разобранную заявку; повторный вызов ничего не ломает.
func (s *server) dropRequest(w http.ResponseWriter, r *http.Request) {
	code := codeOf(r)
	if !validCode(code) {
		writeText(w, http.StatusForbidden, "wrong code")
		return
	}
	id, _ := strconv.Atoi(r.URL.Query().Get("id"))
	s.use(code, false, func(room *room) {
		kept := room.requests[:0]
		for _, queued := range room.requests {
			if queued.ID != id {
				kept = append(kept, queued)
			}
		}
		room.requests = kept
	})
	writeJSON(w, http.StatusOK, map[string]any{"ok": true})
}

// ------------------------------------------------------------------ утилиты

// method пропускает только нужный глагол: остальные получают 405.
func method(w http.ResponseWriter, r *http.Request, want string) bool {
	if r.Method == want {
		return true
	}
	writeText(w, http.StatusMethodNotAllowed, "use "+want)
	return false
}

func codeOf(r *http.Request) string {
	return strings.ToUpper(strings.TrimSpace(r.URL.Query().Get("code")))
}

func validCode(code string) bool {
	if len(code) != codeLen {
		return false
	}
	for _, symbol := range code {
		if (symbol < 'A' || symbol > 'Z') && (symbol < '0' || symbol > '9') {
			return false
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

// truncate режет по рунам: имя хоста может быть не латиницей.
func truncate(value string, limit int) string {
	if len(value) <= limit {
		return value
	}
	runes := []rune(value)
	if len(runes) <= limit {
		return value
	}
	return string(runes[:limit])
}

func writeText(w http.ResponseWriter, status int, text string) {
	writeBody(w, status, "text/plain; charset=utf-8", []byte(text))
}

func writeJSON(w http.ResponseWriter, status int, body any) {
	payload, err := json.Marshal(body)
	if err != nil {
		writeText(w, http.StatusInternalServerError, "cannot encode json")
		return
	}
	writeBody(w, status, "application/json; charset=utf-8", payload)
}

// writeBody — единственное место, где выставляются заголовки ответа.
func writeBody(w http.ResponseWriter, status int, contentType string, payload []byte) {
	w.Header().Set("Content-Type", contentType)
	w.Header().Set("Content-Length", strconv.Itoa(len(payload)))
	w.Header().Set("Cache-Control", "no-store")
	w.WriteHeader(status)
	if _, err := w.Write(payload); err != nil {
		log.Printf("discbox-relay: ответ не ушёл: %v", err)
	}
}

func envOr(name, fallback string) string {
	if value := strings.TrimSpace(os.Getenv(name)); value != "" {
		return value
	}
	return fallback
}
