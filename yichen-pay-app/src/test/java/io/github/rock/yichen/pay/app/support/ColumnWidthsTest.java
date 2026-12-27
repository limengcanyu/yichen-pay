package io.github.rock.yichen.pay.app.support;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 列宽守卫本身的行为（ADR 0192）：放行 null、恰好等宽通过、多一个字符拒绝、未登记列是编码错误。 */
class ColumnWidthsTest {

    @Test
    @DisplayName("null 直接放行，非空语义留在各聚合原有的 requireText")
    void passesNull() {
        assertNull(ColumnWidths.requireWithin(ColumnWidths.MERCHANT_CODE, null));
    }

    @Test
    @DisplayName("恰好等于列宽通过，原样返回；多一个字符抛 400 级异常，消息带表列名与实收长度")
    void rejectsOverflow() {
        int width = ColumnWidths.widthOf(ColumnWidths.MERCHANT_CODE);
        String exact = "x".repeat(width);

        assertEquals(exact, ColumnWidths.requireWithin(ColumnWidths.MERCHANT_CODE, exact));

        IllegalArgumentException error = assertThrows(
                IllegalArgumentException.class,
                () -> ColumnWidths.requireWithin(ColumnWidths.MERCHANT_CODE, exact + "y"));
        assertTrue(error.getMessage().contains(ColumnWidths.MERCHANT_CODE), error.getMessage());
        assertTrue(error.getMessage().contains("最多 " + width + " 字"), error.getMessage());
        assertTrue(error.getMessage().contains("实收 " + (width + 1) + " 字"), error.getMessage());
    }

    @Test
    @DisplayName("未登记的列是编码错误（500 级），不静默放过")
    void unknownColumnIsProgrammingError() {
        IllegalStateException error =
                assertThrows(IllegalStateException.class, () -> ColumnWidths.widthOf("plan.no_such_column"));
        assertTrue(error.getMessage().contains("plan.no_such_column"), error.getMessage());
    }

    @Test
    @DisplayName("每个登记列都能拿到正数宽度，且边界恰好在宽度处")
    void everyRegisteredColumnIsUsable() throws IllegalAccessException {
        List<String> columns = new ArrayList<>();
        for (Field field : ColumnWidths.class.getDeclaredFields()) {
            if (Modifier.isStatic(field.getModifiers())
                    && Modifier.isPublic(field.getModifiers())
                    && field.getType() == String.class) {
                columns.add((String) field.get(null));
            }
        }

        assertTrue(columns.size() >= 16, "登记列只有 " + columns.size() + " 个，常量表被改薄了");
        for (String column : columns) {
            int width = ColumnWidths.widthOf(column);
            assertTrue(width > 0, column + " 的宽度是 " + width);
            String exact = "x".repeat(width);
            assertEquals(exact, ColumnWidths.requireWithin(column, exact), column);
            assertThrows(IllegalArgumentException.class, () -> ColumnWidths.requireWithin(column, exact + "y"), column);
        }
    }
}
