// Acceso a datos: SQLite (local) o DynamoDB (AWS) segun DB_ENGINE.
const path = require("path");
const fs = require("fs");

const DB_ENGINE = (process.env.DB_ENGINE || "sqlite").toLowerCase();
const SQLITE_PATH = process.env.SQLITE_PATH || "/data/products.db";
const TABLE_NAME = process.env.TABLE_NAME || "products_table";
const AWS_REGION = process.env.AWS_REGION || "us-east-2";

function sqliteStore() {
  const Database = require("better-sqlite3");
  fs.mkdirSync(path.dirname(SQLITE_PATH), { recursive: true });
  const db = new Database(SQLITE_PATH);
  db.exec(`CREATE TABLE IF NOT EXISTS products (
    id TEXT PRIMARY KEY,
    name TEXT NOT NULL,
    price REAL NOT NULL,
    stock INTEGER NOT NULL
  )`);
  return {
    description: SQLITE_PATH,
    async list() {
      return db.prepare("SELECT * FROM products").all();
    },
    async get(id) {
      return db.prepare("SELECT * FROM products WHERE id = ?").get(id) || null;
    },
    async put(p) {
      db.prepare(
        "INSERT OR REPLACE INTO products (id, name, price, stock) VALUES (@id, @name, @price, @stock)"
      ).run(p);
      return p;
    },
    async remove(id) {
      return db.prepare("DELETE FROM products WHERE id = ?").run(id).changes > 0;
    },
  };
}

function dynamoStore() {
  const { DynamoDBClient } = require("@aws-sdk/client-dynamodb");
  const {
    DynamoDBDocumentClient,
    ScanCommand,
    GetCommand,
    PutCommand,
    DeleteCommand,
  } = require("@aws-sdk/lib-dynamodb");
  const doc = DynamoDBDocumentClient.from(new DynamoDBClient({ region: AWS_REGION }));
  return {
    description: TABLE_NAME,
    async list() {
      const items = [];
      let ExclusiveStartKey;
      do {
        const r = await doc.send(new ScanCommand({ TableName: TABLE_NAME, ExclusiveStartKey }));
        items.push(...(r.Items || []));
        ExclusiveStartKey = r.LastEvaluatedKey;
      } while (ExclusiveStartKey);
      return items;
    },
    async get(id) {
      const r = await doc.send(new GetCommand({ TableName: TABLE_NAME, Key: { id }, ConsistentRead: true }));
      return r.Item || null;
    },
    async put(p) {
      await doc.send(new PutCommand({ TableName: TABLE_NAME, Item: p }));
      return p;
    },
    async remove(id) {
      const r = await doc.send(new DeleteCommand({ TableName: TABLE_NAME, Key: { id }, ReturnValues: "ALL_OLD" }));
      return Boolean(r.Attributes);
    },
  };
}

module.exports = {
  DB_ENGINE,
  store: DB_ENGINE === "dynamodb" ? dynamoStore() : sqliteStore(),
};
