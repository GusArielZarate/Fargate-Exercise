// Orders API: CRUD de pedidos.
// DB_ENGINE=sqlite usa SQLite (local), DB_ENGINE=dynamodb usa DynamoDB (AWS).
package main

import (
	"encoding/json"
	"errors"
	"log"
	"net/http"
	"os"
	"strings"
	"time"

	"github.com/google/uuid"
)

type Order struct {
	ID        string `json:"id" dynamodbav:"id"`
	UserID    string `json:"user_id" dynamodbav:"user_id"`
	ProductID string `json:"product_id" dynamodbav:"product_id"`
	Quantity  int    `json:"quantity" dynamodbav:"quantity"`
	Status    string `json:"status" dynamodbav:"status"`
	CreatedAt string `json:"created_at" dynamodbav:"created_at"`
}

// Store es la interfaz comun de SQLite y DynamoDB.
type Store interface {
	List() ([]Order, error)
	Get(id string) (*Order, error) // nil, nil si no existe
	Put(o Order) error             // crea o reemplaza
	Delete(id string) (bool, error)
	Description() string
}

var (
	store    Store
	dbEngine = strings.ToLower(getenv("DB_ENGINE", "sqlite"))
)

func getenv(key, def string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return def
}

func main() {
	var err error
	if dbEngine == "dynamodb" {
		store, err = NewDynamoStore(getenv("TABLE_NAME", "orders_table"), getenv("AWS_REGION", "us-east-2"))
	} else {
		store, err = NewSQLiteStore(getenv("SQLITE_PATH", "/data/orders.db"))
	}
	if err != nil {
		log.Fatalf("cannot init store: %v", err)
	}

	mux := http.NewServeMux()
	mux.HandleFunc("GET /{$}", health)
	mux.HandleFunc("GET /health", health)
	mux.HandleFunc("GET /orders", listOrders)
	mux.HandleFunc("POST /orders", createOrder)
	mux.HandleFunc("GET /orders/{id}", getOrder)
	mux.HandleFunc("PUT /orders/{id}", updateOrder)
	mux.HandleFunc("DELETE /orders/{id}", deleteOrder)
	mux.HandleFunc("/", func(w http.ResponseWriter, r *http.Request) {
		writeJSON(w, http.StatusNotFound, map[string]string{"error": "route not found"})
	})

	port := getenv("PORT", "8002")
	log.Printf("orders-api listening on :%s (db_engine=%s, database=%s)", port, dbEngine, store.Description())
	log.Fatal(http.ListenAndServe(":"+port, logRequests(mux)))
}

func logRequests(next http.Handler) http.Handler {
	return http.HandlerFunc(func(w http.ResponseWriter, r *http.Request) {
		start := time.Now()
		next.ServeHTTP(w, r)
		log.Printf("%s %s (%s)", r.Method, r.URL.Path, time.Since(start))
	})
}

func writeJSON(w http.ResponseWriter, status int, v any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(v)
}

func serverError(w http.ResponseWriter, err error) {
	log.Printf("error: %v", err)
	writeJSON(w, http.StatusInternalServerError, map[string]string{"error": err.Error()})
}

func health(w http.ResponseWriter, r *http.Request) {
	writeJSON(w, http.StatusOK, map[string]string{
		"service": "orders-api", "status": "ok", "db_engine": dbEngine, "database": store.Description(),
	})
}

func listOrders(w http.ResponseWriter, r *http.Request) {
	orders, err := store.List()
	if err != nil {
		serverError(w, err)
		return
	}
	if orders == nil {
		orders = []Order{}
	}
	writeJSON(w, http.StatusOK, orders)
}

func getOrder(w http.ResponseWriter, r *http.Request) {
	o, err := store.Get(r.PathValue("id"))
	if err != nil {
		serverError(w, err)
		return
	}
	if o == nil {
		writeJSON(w, http.StatusNotFound, map[string]string{"error": "order not found"})
		return
	}
	writeJSON(w, http.StatusOK, o)
}

type orderInput struct {
	UserID    *string `json:"user_id"`
	ProductID *string `json:"product_id"`
	Quantity  *int    `json:"quantity"`
	Status    *string `json:"status"`
}

func decodeInput(r *http.Request) (orderInput, error) {
	var in orderInput
	if err := json.NewDecoder(r.Body).Decode(&in); err != nil {
		return in, errors.New("invalid JSON body")
	}
	return in, nil
}

func createOrder(w http.ResponseWriter, r *http.Request) {
	in, err := decodeInput(r)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	if in.UserID == nil || in.ProductID == nil || in.Quantity == nil || *in.Quantity <= 0 {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": "user_id, product_id and quantity (>0) are required"})
		return
	}
	o := Order{
		ID:        uuid.NewString(),
		UserID:    *in.UserID,
		ProductID: *in.ProductID,
		Quantity:  *in.Quantity,
		Status:    "pending",
		CreatedAt: time.Now().UTC().Format(time.RFC3339),
	}
	if in.Status != nil && *in.Status != "" {
		o.Status = *in.Status
	}
	if err := store.Put(o); err != nil {
		serverError(w, err)
		return
	}
	writeJSON(w, http.StatusCreated, o)
}

func updateOrder(w http.ResponseWriter, r *http.Request) {
	o, err := store.Get(r.PathValue("id"))
	if err != nil {
		serverError(w, err)
		return
	}
	if o == nil {
		writeJSON(w, http.StatusNotFound, map[string]string{"error": "order not found"})
		return
	}
	in, err := decodeInput(r)
	if err != nil {
		writeJSON(w, http.StatusBadRequest, map[string]string{"error": err.Error()})
		return
	}
	if in.UserID != nil {
		o.UserID = *in.UserID
	}
	if in.ProductID != nil {
		o.ProductID = *in.ProductID
	}
	if in.Quantity != nil {
		o.Quantity = *in.Quantity
	}
	if in.Status != nil {
		o.Status = *in.Status
	}
	if err := store.Put(*o); err != nil {
		serverError(w, err)
		return
	}
	writeJSON(w, http.StatusOK, o)
}

func deleteOrder(w http.ResponseWriter, r *http.Request) {
	id := r.PathValue("id")
	ok, err := store.Delete(id)
	if err != nil {
		serverError(w, err)
		return
	}
	if !ok {
		writeJSON(w, http.StatusNotFound, map[string]string{"error": "order not found"})
		return
	}
	writeJSON(w, http.StatusOK, map[string]string{"message": "order deleted", "id": id})
}
