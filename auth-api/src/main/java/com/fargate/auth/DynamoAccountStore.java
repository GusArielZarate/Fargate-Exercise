package com.fargate.auth;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.dynamodb.DynamoDbClient;
import software.amazon.awssdk.services.dynamodb.model.AttributeValue;
import software.amazon.awssdk.services.dynamodb.model.ConditionalCheckFailedException;
import software.amazon.awssdk.services.dynamodb.model.DeleteItemResponse;
import software.amazon.awssdk.services.dynamodb.model.ReturnValue;
import software.amazon.awssdk.services.dynamodb.model.ScanRequest;
import software.amazon.awssdk.services.dynamodb.model.ScanResponse;

// Tabla DynamoDB con clave de particion username (String).
public class DynamoAccountStore implements AccountStore {
    private final DynamoDbClient client;
    private final String table;

    public DynamoAccountStore(String table, String region) {
        this.table = table;
        this.client = DynamoDbClient.builder().region(Region.of(region)).build();
    }

    private static AttributeValue s(String v) {
        return AttributeValue.builder().s(v).build();
    }

    @Override
    public boolean create(Account a) {
        try {
            client.putItem(b -> b.tableName(table)
                    .item(Map.of("username", s(a.username()), "password_hash", s(a.passwordHash()),
                            "salt", s(a.salt()), "created_at", s(a.createdAt())))
                    .conditionExpression("attribute_not_exists(username)"));
            return true;
        } catch (ConditionalCheckFailedException e) {
            return false;
        }
    }

    @Override
    public Account find(String username) {
        Map<String, AttributeValue> item = client.getItem(b -> b.tableName(table)
                .key(Map.of("username", s(username))).consistentRead(true)).item();
        if (item == null || item.isEmpty()) return null;
        return new Account(item.get("username").s(), item.get("password_hash").s(),
                item.get("salt").s(), item.get("created_at").s());
    }

    @Override
    public List<Map<String, Object>> list() {
        List<Map<String, Object>> out = new ArrayList<>();
        Map<String, AttributeValue> lastKey = null;
        do {
            ScanRequest.Builder req = ScanRequest.builder().tableName(table)
                    .projectionExpression("username, created_at");
            if (lastKey != null) req.exclusiveStartKey(lastKey);
            ScanResponse resp = client.scan(req.build());
            for (Map<String, AttributeValue> it : resp.items()) {
                out.add(Map.of("username", it.get("username").s(), "created_at", it.get("created_at").s()));
            }
            lastKey = resp.hasLastEvaluatedKey() ? resp.lastEvaluatedKey() : null;
        } while (lastKey != null);
        return out;
    }

    @Override
    public boolean delete(String username) {
        DeleteItemResponse resp = client.deleteItem(b -> b.tableName(table)
                .key(Map.of("username", s(username))).returnValues(ReturnValue.ALL_OLD));
        return resp.hasAttributes() && !resp.attributes().isEmpty();
    }

    @Override
    public String description() {
        return table;
    }
}
