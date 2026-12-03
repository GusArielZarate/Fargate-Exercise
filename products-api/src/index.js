// Products API: CRUD de productos.
const express = require("express");
const { randomUUID } = require("crypto");
const { DB_ENGINE, store } = require("./db");

const app = express();
app.use(express.json());
app.use((req, res, next) => {
  res.on("finish", () => console.log(`${req.method} ${req.originalUrl} -> ${res.statusCode}`));
  next();
});

// Envuelve los handlers async para responder los errores como JSON.
const h = (fn) => (req, res) =>
  fn(req, res).catch((err) => {
    console.error(err);
    res.status(500).json({ error: err.message });
  });

function validate(body, partial) {
  const errors = [];
  if (!partial || body.name !== undefined) {
    if (typeof body.name !== "string" || !body.name.trim()) errors.push("name must be a non-empty string");
  }
  if (!partial || body.price !== undefined) {
    if (typeof body.price !== "number" || body.price < 0) errors.push("price must be a number >= 0");
  }
  if (!partial || body.stock !== undefined) {
    if (!Number.isInteger(body.stock) || body.stock < 0) errors.push("stock must be an integer >= 0");
  }
  return errors;
}

const health = (req, res) =>
  res.json({ service: "products-api", status: "ok", db_engine: DB_ENGINE, database: store.description });
app.get("/", health);
app.get("/health", health);

app.get("/products", h(async (req, res) => res.json(await store.list())));

app.get("/products/:id", h(async (req, res) => {
  const p = await store.get(req.params.id);
  if (!p) return res.status(404).json({ error: "product not found" });
  res.json(p);
}));

app.post("/products", h(async (req, res) => {
  const body = req.body || {};
  const errors = validate(body, false);
  if (errors.length) return res.status(400).json({ error: errors.join("; ") });
  const p = { id: randomUUID(), name: body.name.trim(), price: body.price, stock: body.stock };
  res.status(201).json(await store.put(p));
}));

app.put("/products/:id", h(async (req, res) => {
  const current = await store.get(req.params.id);
  if (!current) return res.status(404).json({ error: "product not found" });
  const body = req.body || {};
  const errors = validate(body, true);
  if (errors.length) return res.status(400).json({ error: errors.join("; ") });
  const p = {
    ...current,
    ...(body.name !== undefined && { name: body.name.trim() }),
    ...(body.price !== undefined && { price: body.price }),
    ...(body.stock !== undefined && { stock: body.stock }),
  };
  res.json(await store.put(p));
}));

app.delete("/products/:id", h(async (req, res) => {
  if (!(await store.remove(req.params.id))) return res.status(404).json({ error: "product not found" });
  res.json({ message: "product deleted", id: req.params.id });
}));

app.use((req, res) => res.status(404).json({ error: "route not found" }));

const PORT = Number(process.env.PORT || 8003);
app.listen(PORT, "0.0.0.0", () =>
  console.log(`products-api listening on :${PORT} (db_engine=${DB_ENGINE}, database=${store.description})`)
);
