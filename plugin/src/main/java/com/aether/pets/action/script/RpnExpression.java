package com.aether.pets.action.script;

import com.aether.common.math.FastTrig;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

/**
 * Load-time shunting-yard compiler converting arithmetic action formulas into flat RPN bytecode
 * with literal constant folding and zero-allocation evaluation on a caller-provided scratch stack.
 */
public final class RpnExpression {

    private static final byte OP_CONST = 1;
    private static final byte OP_VAR_T = 2;
    private static final byte OP_VAR_P = 3;
    private static final byte OP_VAR_ENV = 4;
    private static final byte OP_ADD = 10;
    private static final byte OP_SUB = 11;
    private static final byte OP_MUL = 12;
    private static final byte OP_DIV = 13;
    private static final byte OP_POW = 14;
    private static final byte OP_NEG = 15;
    private static final byte OP_SIN = 20;
    private static final byte OP_COS = 21;
    private static final byte OP_ABS = 22;
    private static final byte OP_SQRT = 23;
    private static final byte OP_MIN = 24;
    private static final byte OP_MAX = 25;
    private static final byte OP_CLAMP = 26;
    private static final byte OP_SMOOTHSTEP = 27;

    public static final int SCRATCH_STACK_SIZE = 16;

    private final byte[] ops;
    private final double[] consts;

    private RpnExpression(byte[] ops, double[] consts) {
        this.ops = ops;
        this.consts = consts;
    }

    /**
     * Evaluates this compiled expression without any heap allocation using {@code stack}.
     */
    public double eval(double t, double p, double env, double[] stack) {
        int sp = 0;
        int cp = 0;
        for (byte op : ops) {
            switch (op) {
                case OP_CONST -> stack[sp++] = consts[cp++];
                case OP_VAR_T -> stack[sp++] = t;
                case OP_VAR_P -> stack[sp++] = p;
                case OP_VAR_ENV -> stack[sp++] = env;
                case OP_ADD -> {
                    double b = stack[--sp];
                    stack[sp - 1] += b;
                }
                case OP_SUB -> {
                    double b = stack[--sp];
                    stack[sp - 1] -= b;
                }
                case OP_MUL -> {
                    double b = stack[--sp];
                    stack[sp - 1] *= b;
                }
                case OP_DIV -> {
                    double b = stack[--sp];
                    stack[sp - 1] = Math.abs(b) < 1.0e-12 ? 0.0 : stack[sp - 1] / b;
                }
                case OP_POW -> {
                    double b = stack[--sp];
                    stack[sp - 1] = Math.pow(stack[sp - 1], b);
                }
                case OP_NEG -> stack[sp - 1] = -stack[sp - 1];
                case OP_SIN -> stack[sp - 1] = FastTrig.sin(stack[sp - 1]);
                case OP_COS -> stack[sp - 1] = FastTrig.cos(stack[sp - 1]);
                case OP_ABS -> stack[sp - 1] = Math.abs(stack[sp - 1]);
                case OP_SQRT -> {
                    double a = stack[sp - 1];
                    stack[sp - 1] = a <= 0.0 ? 0.0 : Math.sqrt(a);
                }
                case OP_MIN -> {
                    double b = stack[--sp];
                    stack[sp - 1] = Math.min(stack[sp - 1], b);
                }
                case OP_MAX -> {
                    double b = stack[--sp];
                    stack[sp - 1] = Math.max(stack[sp - 1], b);
                }
                case OP_CLAMP -> {
                    double hi = stack[--sp];
                    double lo = stack[--sp];
                    double x = stack[sp - 1];
                    stack[sp - 1] = Math.max(lo, Math.min(hi, x));
                }
                case OP_SMOOTHSTEP -> {
                    double x = Math.max(0.0, Math.min(1.0, stack[sp - 1]));
                    stack[sp - 1] = x * x * (3.0 - 2.0 * x);
                }
                default -> {
                }
            }
        }
        return sp > 0 ? stack[sp - 1] : 0.0;
    }

    public static RpnExpression compile(String source) {
        if (source == null || source.isBlank()) {
            return constant(0.0);
        }
        List<Token> tokens = tokenize(source);
        List<Token> rpn = toRpn(tokens);
        return buildAndFold(rpn);
    }

    public static RpnExpression constant(double value) {
        return new RpnExpression(new byte[]{OP_CONST}, new double[]{value});
    }

    private enum TokenType {
        NUMBER, IDENT, OP, LPAREN, RPAREN, COMMA
    }

    private record Token(TokenType type, String text, double number, boolean unary) {
    }

    private static List<Token> tokenize(String expr) {
        List<Token> out = new ArrayList<>(16);
        int len = expr.length();
        int i = 0;
        boolean expectUnary = true;
        while (i < len) {
            char ch = expr.charAt(i);
            if (Character.isWhitespace(ch)) {
                i++;
                continue;
            }
            if ((ch >= '0' && ch <= '9') || ch == '.') {
                int start = i;
                while (i < len) {
                    char c = expr.charAt(i);
                    if ((c >= '0' && c <= '9') || c == '.') {
                        i++;
                    } else {
                        break;
                    }
                }
                double val = Double.parseDouble(expr.substring(start, i));
                out.add(new Token(TokenType.NUMBER, "", val, false));
                expectUnary = false;
                continue;
            }
            if ((ch >= 'a' && ch <= 'z') || (ch >= 'A' && ch <= 'Z') || ch == '_') {
                int start = i;
                while (i < len) {
                    char c = expr.charAt(i);
                    if (Character.isLetterOrDigit(c) || c == '_') {
                        i++;
                    } else {
                        break;
                    }
                }
                out.add(new Token(TokenType.IDENT, expr.substring(start, i), 0.0, false));
                expectUnary = false;
                continue;
            }
            if (ch == '(') {
                out.add(new Token(TokenType.LPAREN, "(", 0.0, false));
                expectUnary = true;
                i++;
                continue;
            }
            if (ch == ')') {
                out.add(new Token(TokenType.RPAREN, ")", 0.0, false));
                expectUnary = false;
                i++;
                continue;
            }
            if (ch == ',') {
                out.add(new Token(TokenType.COMMA, ",", 0.0, false));
                expectUnary = true;
                i++;
                continue;
            }
            if (ch == '+' || ch == '-' || ch == '*' || ch == '/' || ch == '^') {
                if (ch == '+' && expectUnary) {
                    i++;
                    continue;
                }
                out.add(new Token(TokenType.OP, String.valueOf(ch), 0.0, ch == '-' && expectUnary));
                expectUnary = true;
                i++;
                continue;
            }
            throw new IllegalArgumentException("表达式中包含不支持的字符 '" + ch + "'");
        }
        return out;
    }

    private static List<Token> toRpn(List<Token> tokens) {
        List<Token> output = new ArrayList<>(tokens.size());
        Deque<Token> ops = new ArrayDeque<>();
        int size = tokens.size();
        for (int i = 0; i < size; i++) {
            Token tok = tokens.get(i);
            switch (tok.type()) {
                case NUMBER -> output.add(tok);
                case IDENT -> {
                    boolean isFunc = (i + 1 < size) && tokens.get(i + 1).type() == TokenType.LPAREN;
                    if (isFunc) {
                        ops.push(tok);
                    } else {
                        output.add(tok);
                    }
                }
                case COMMA -> {
                    while (!ops.isEmpty() && ops.peek().type() != TokenType.LPAREN) {
                        output.add(ops.pop());
                    }
                    if (ops.isEmpty()) {
                        throw new IllegalArgumentException("表达式函数参数分隔符 ',' 位置不合法");
                    }
                }
                case OP -> {
                    int prec = precedence(tok);
                    boolean rightAssoc = tok.unary() || "^".equals(tok.text());
                    while (!ops.isEmpty() && ops.peek().type() == TokenType.OP) {
                        int topPrec = precedence(ops.peek());
                        if ((!rightAssoc && prec <= topPrec) || (rightAssoc && prec < topPrec)) {
                            output.add(ops.pop());
                        } else {
                            break;
                        }
                    }
                    ops.push(tok);
                }
                case LPAREN -> ops.push(tok);
                case RPAREN -> {
                    while (!ops.isEmpty() && ops.peek().type() != TokenType.LPAREN) {
                        output.add(ops.pop());
                    }
                    if (ops.isEmpty()) {
                        throw new IllegalArgumentException("表达式括号不匹配");
                    }
                    ops.pop();
                    if (!ops.isEmpty() && ops.peek().type() == TokenType.IDENT) {
                        output.add(ops.pop());
                    }
                }
            }
        }
        while (!ops.isEmpty()) {
            Token top = ops.pop();
            if (top.type() == TokenType.LPAREN) {
                throw new IllegalArgumentException("表达式存在未闭合的左括号");
            }
            output.add(top);
        }
        return output;
    }

    private static int precedence(Token op) {
        if (op.unary()) return 4;
        return switch (op.text()) {
            case "+", "-" -> 1;
            case "*", "/" -> 2;
            case "^" -> 3;
            default -> 0;
        };
    }

    private static RpnExpression buildAndFold(List<Token> rpn) {
        List<Byte> opList = new ArrayList<>(rpn.size());
        List<Double> constList = new ArrayList<>();
        // Track constant values along a parallel stack so pure literal subtrees fold at compile time
        List<Boolean> isConstStack = new ArrayList<>();
        List<Double> valStack = new ArrayList<>();

        for (Token tok : rpn) {
            if (tok.type() == TokenType.NUMBER) {
                pushConst(opList, constList, isConstStack, valStack, tok.number());
                continue;
            }
            if (tok.type() == TokenType.IDENT) {
                String name = tok.text().toLowerCase(Locale.ROOT);
                switch (name) {
                    case "pi" -> pushConst(opList, constList, isConstStack, valStack, Math.PI);
                    case "tau" -> pushConst(opList, constList, isConstStack, valStack, Math.PI * 2.0);
                    case "t" -> pushVar(opList, isConstStack, valStack, OP_VAR_T);
                    case "p" -> pushVar(opList, isConstStack, valStack, OP_VAR_P);
                    case "env" -> pushVar(opList, isConstStack, valStack, OP_VAR_ENV);
                    case "sin" -> applyUnary(opList, constList, isConstStack, valStack, OP_SIN);
                    case "cos" -> applyUnary(opList, constList, isConstStack, valStack, OP_COS);
                    case "abs" -> applyUnary(opList, constList, isConstStack, valStack, OP_ABS);
                    case "sqrt" -> applyUnary(opList, constList, isConstStack, valStack, OP_SQRT);
                    case "smoothstep" -> applyUnary(opList, constList, isConstStack, valStack, OP_SMOOTHSTEP);
                    case "min" -> applyBinary(opList, constList, isConstStack, valStack, OP_MIN);
                    case "max" -> applyBinary(opList, constList, isConstStack, valStack, OP_MAX);
                    case "clamp" -> {
                        if (isConstStack.size() < 3) {
                            throw new IllegalArgumentException("clamp(x, min, max) 需要 3 个参数");
                        }
                        boolean c3 = popBool(isConstStack);
                        boolean c2 = popBool(isConstStack);
                        boolean c1 = popBool(isConstStack);
                        double hi = popDouble(valStack);
                        double lo = popDouble(valStack);
                        double x = popDouble(valStack);
                        if (c1 && c2 && c3) {
                            popLastConst(opList, constList, 3);
                            pushConst(opList, constList, isConstStack, valStack, Math.max(lo, Math.min(hi, x)));
                        } else {
                            opList.add(OP_CLAMP);
                            isConstStack.add(false);
                            valStack.add(0.0);
                        }
                    }
                    default -> throw new IllegalArgumentException("未知变量或函数 '" + tok.text() + "'");
                }
                continue;
            }
            if (tok.type() == TokenType.OP) {
                if (tok.unary()) {
                    applyUnary(opList, constList, isConstStack, valStack, OP_NEG);
                } else {
                    byte opCode = switch (tok.text()) {
                        case "+" -> OP_ADD;
                        case "-" -> OP_SUB;
                        case "*" -> OP_MUL;
                        case "/" -> OP_DIV;
                        case "^" -> OP_POW;
                        default -> throw new IllegalArgumentException("未知运算符 '" + tok.text() + "'");
                    };
                    applyBinary(opList, constList, isConstStack, valStack, opCode);
                }
            }
        }

        if (isConstStack.size() != 1 || opList.isEmpty()) {
            throw new IllegalArgumentException("表达式语法不完整");
        }
        int depth = 0;
        int maxDepth = 0;
        for (byte op : opList) {
            switch (op) {
                case OP_CONST, OP_VAR_T, OP_VAR_P, OP_VAR_ENV -> depth++;
                case OP_ADD, OP_SUB, OP_MUL, OP_DIV, OP_POW, OP_MIN, OP_MAX -> depth--;
                case OP_CLAMP -> depth -= 2;
                default -> {
                }
            }
            if (depth > maxDepth) maxDepth = depth;
        }
        if (maxDepth > SCRATCH_STACK_SIZE) {
            throw new IllegalArgumentException("表达式嵌套深度超出最大栈限制 " + SCRATCH_STACK_SIZE);
        }

        byte[] opsArr = new byte[opList.size()];
        for (int i = 0; i < opsArr.length; i++) {
            opsArr[i] = opList.get(i);
        }
        double[] constsArr = new double[constList.size()];
        for (int i = 0; i < constsArr.length; i++) {
            constsArr[i] = constList.get(i);
        }
        return new RpnExpression(opsArr, constsArr);
    }

    private static void pushConst(
        List<Byte> opList,
        List<Double> constList,
        List<Boolean> isConstStack,
        List<Double> valStack,
        double value
    ) {
        opList.add(OP_CONST);
        constList.add(value);
        isConstStack.add(true);
        valStack.add(value);
    }

    private static void pushVar(
        List<Byte> opList,
        List<Boolean> isConstStack,
        List<Double> valStack,
        byte opCode
    ) {
        opList.add(opCode);
        isConstStack.add(false);
        valStack.add(0.0);
    }

    private static void applyUnary(
        List<Byte> opList,
        List<Double> constList,
        List<Boolean> isConstStack,
        List<Double> valStack,
        byte opCode
    ) {
        if (isConstStack.isEmpty()) {
            throw new IllegalArgumentException("缺少一元运算操作数");
        }
        boolean c = popBool(isConstStack);
        double v = popDouble(valStack);
        if (c) {
            popLastConst(opList, constList, 1);
            double folded = switch (opCode) {
                case OP_NEG -> -v;
                case OP_SIN -> Math.sin(v);
                case OP_COS -> Math.cos(v);
                case OP_ABS -> Math.abs(v);
                case OP_SQRT -> v <= 0.0 ? 0.0 : Math.sqrt(v);
                case OP_SMOOTHSTEP -> {
                    double x = Math.max(0.0, Math.min(1.0, v));
                    yield x * x * (3.0 - 2.0 * x);
                }
                default -> 0.0;
            };
            pushConst(opList, constList, isConstStack, valStack, folded);
        } else {
            opList.add(opCode);
            isConstStack.add(false);
            valStack.add(0.0);
        }
    }

    private static void applyBinary(
        List<Byte> opList,
        List<Double> constList,
        List<Boolean> isConstStack,
        List<Double> valStack,
        byte opCode
    ) {
        if (isConstStack.size() < 2) {
            throw new IllegalArgumentException("缺少二元运算操作数");
        }
        boolean cb = popBool(isConstStack);
        boolean ca = popBool(isConstStack);
        double b = popDouble(valStack);
        double a = popDouble(valStack);
        if (ca && cb) {
            popLastConst(opList, constList, 2);
            double folded = switch (opCode) {
                case OP_ADD -> a + b;
                case OP_SUB -> a - b;
                case OP_MUL -> a * b;
                case OP_DIV -> Math.abs(b) < 1.0e-12 ? 0.0 : a / b;
                case OP_POW -> Math.pow(a, b);
                case OP_MIN -> Math.min(a, b);
                case OP_MAX -> Math.max(a, b);
                default -> 0.0;
            };
            pushConst(opList, constList, isConstStack, valStack, folded);
        } else {
            opList.add(opCode);
            isConstStack.add(false);
            valStack.add(0.0);
        }
    }

    private static boolean popBool(List<Boolean> list) {
        return list.remove(list.size() - 1);
    }

    private static double popDouble(List<Double> list) {
        return list.remove(list.size() - 1);
    }

    private static void popLastConst(List<Byte> opList, List<Double> constList, int count) {
        for (int i = 0; i < count; i++) {
            opList.remove(opList.size() - 1);
            constList.remove(constList.size() - 1);
        }
    }
}
