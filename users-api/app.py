# Users API: CRUD de usuarios.
# DB_ENGINE=sqlite usa SQLite (local), DB_ENGINE=dynamodb usa DynamoDB (AWS).
import os
import sqlite3
import uuid

from flask import Flask, jsonify, request

SERVICE = "users-api"
DB_ENGINE = os.getenv("DB_ENGINE", "sqlite").lower()
SQLITE_PATH = os.getenv("SQLITE_PATH", "/data/users.db")
TABLE_NAME = os.getenv("TABLE_NAME", "users_table")
AWS_REGION = os.getenv("AWS_REGION", "us-east-2")
FIELDS = ("name", "email")


class SQLiteRepo:
    def __init__(self, path):
        self.path = path
        os.makedirs(os.path.dirname(path) or ".", exist_ok=True)
        with self._conn() as c:
            c.execute(
                "CREATE TABLE IF NOT EXISTS users ("
                "id TEXT PRIMARY KEY, name TEXT NOT NULL, email TEXT NOT NULL)"
            )

    def _conn(self):
        conn = sqlite3.connect(self.path)
        conn.row_factory = sqlite3.Row
        return conn

    def list(self):
        with self._conn() as c:
            return [dict(r) for r in c.execute("SELECT * FROM users")]

    def get(self, user_id):
        with self._conn() as c:
            row = c.execute("SELECT * FROM users WHERE id = ?", (user_id,)).fetchone()
            return dict(row) if row else None

    def create(self, item):
        with self._conn() as c:
            c.execute(
                "INSERT INTO users (id, name, email) VALUES (?, ?, ?)",
                (item["id"], item["name"], item["email"]),
            )
        return item

    def update(self, user_id, data):
        current = self.get(user_id)
        if not current:
            return None
        current.update({k: data[k] for k in FIELDS if k in data})
        with self._conn() as c:
            c.execute(
                "UPDATE users SET name = ?, email = ? WHERE id = ?",
                (current["name"], current["email"], user_id),
            )
        return current

    def delete(self, user_id):
        with self._conn() as c:
            return c.execute("DELETE FROM users WHERE id = ?", (user_id,)).rowcount > 0


class DynamoRepo:
    def __init__(self, table_name, region):
        import boto3

        self.table = boto3.resource("dynamodb", region_name=region).Table(table_name)

    def list(self):
        resp = self.table.scan()
        items = resp.get("Items", [])
        while "LastEvaluatedKey" in resp:
            resp = self.table.scan(ExclusiveStartKey=resp["LastEvaluatedKey"])
            items.extend(resp.get("Items", []))
        return items

    def get(self, user_id):
        return self.table.get_item(Key={"id": user_id}).get("Item")

    def create(self, item):
        self.table.put_item(Item=item)
        return item

    def update(self, user_id, data):
        current = self.get(user_id)
        if not current:
            return None
        current.update({k: data[k] for k in FIELDS if k in data})
        self.table.put_item(Item=current)
        return current

    def delete(self, user_id):
        resp = self.table.delete_item(Key={"id": user_id}, ReturnValues="ALL_OLD")
        return "Attributes" in resp


repo = DynamoRepo(TABLE_NAME, AWS_REGION) if DB_ENGINE == "dynamodb" else SQLiteRepo(SQLITE_PATH)
app = Flask(__name__)


@app.get("/")
@app.get("/health")
def health():
    target = TABLE_NAME if DB_ENGINE == "dynamodb" else SQLITE_PATH
    return jsonify(service=SERVICE, status="ok", db_engine=DB_ENGINE, database=target)


@app.get("/users")
def list_users():
    return jsonify(repo.list())


@app.get("/users/<user_id>")
def get_user(user_id):
    user = repo.get(user_id)
    return (jsonify(user), 200) if user else (jsonify(error="user not found"), 404)


@app.post("/users")
def create_user():
    data = request.get_json(silent=True) or {}
    missing = [f for f in FIELDS if not data.get(f)]
    if missing:
        return jsonify(error=f"missing fields: {', '.join(missing)}"), 400
    item = {"id": str(uuid.uuid4()), "name": data["name"], "email": data["email"]}
    return jsonify(repo.create(item)), 201


@app.put("/users/<user_id>")
def update_user(user_id):
    data = request.get_json(silent=True) or {}
    user = repo.update(user_id, data)
    return (jsonify(user), 200) if user else (jsonify(error="user not found"), 404)


@app.delete("/users/<user_id>")
def delete_user(user_id):
    if repo.delete(user_id):
        return jsonify(message="user deleted", id=user_id)
    return jsonify(error="user not found"), 404


if __name__ == "__main__":
    app.run(host="0.0.0.0", port=int(os.getenv("PORT", "8000")))
