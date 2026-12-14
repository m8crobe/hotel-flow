package com.hotelflow;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import org.apache.ibatis.type.BaseTypeHandler;
import org.apache.ibatis.type.JdbcType;
import org.apache.ibatis.type.MappedTypes;

import java.io.IOException;
import java.sql.*;

/** Preserve structured jsonb snapshots through MyBatis and HTTP serialization. */
@MappedTypes(JsonNode.class)
public class JsonColumnHandler extends BaseTypeHandler<JsonNode> {
    private static final ObjectMapper JSON = new ObjectMapper();

    private JsonNode read(String value) throws SQLException {
        try {
            return value == null ? null : JSON.readTree(value);
        } catch (IOException e) {
            throw new SQLException("Invalid JSON in stored snapshot", e);
        }
    }

    @Override
    public void setNonNullParameter(
            PreparedStatement statement, int index, JsonNode value, JdbcType type)
            throws SQLException {
        statement.setObject(index, value.toString(), Types.OTHER);
    }

    @Override
    public JsonNode getNullableResult(ResultSet result, String column) throws SQLException {
        return read(result.getString(column));
    }

    @Override
    public JsonNode getNullableResult(ResultSet result, int index) throws SQLException {
        return read(result.getString(index));
    }

    @Override
    public JsonNode getNullableResult(CallableStatement statement, int index) throws SQLException {
        return read(statement.getString(index));
    }
}
