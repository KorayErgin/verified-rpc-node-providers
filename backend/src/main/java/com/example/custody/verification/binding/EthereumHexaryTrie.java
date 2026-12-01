package com.example.custody.verification.binding;

import org.bouncycastle.jcajce.provider.digest.Keccak;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

final class EthereumHexaryTrie {
    private Node root;

    void put(byte[] key, byte[] value) {
        root = insert(root, toNibbles(key), value);
    }

    byte[] rootHash() {
        if (root == null) return keccak(EthereumRlp.encode(new byte[0]));
        return keccak(encode(root));
    }

    private Node insert(Node node, int[] path, byte[] value) {
        if (node == null) return Node.leaf(path, value);

        if (node.type == Type.LEAF) {
            int common = commonPrefix(node.path, path);
            if (common == node.path.length && common == path.length)
                return Node.leaf(path, value);
            Node branch = Node.branch();
            if (common == node.path.length)
                branch = Node.branchWithValue(branch.children, node.value);
            else
                branch = putBranchChild(branch, node.path[common],
                        Node.leaf(slice(node.path, common + 1), node.value));
            if (common == path.length)
                branch = Node.branchWithValue(branch.children, value);
            else
                branch = putBranchChild(branch, path[common],
                        Node.leaf(slice(path, common + 1), value));
            return common == 0 ? branch : Node.extension(slice(node.path, 0, common), branch);
        }

        if (node.type == Type.EXTENSION) {
            int common = commonPrefix(node.path, path);
            if (common == node.path.length) {
                Node child = insert(node.child, slice(path, common), value);
                return Node.extension(node.path, child);
            }
            Node branch = Node.branch();
            if (node.path.length - common == 1)
                branch = putBranchChild(branch, node.path[common], node.child);
            else
                branch = putBranchChild(branch, node.path[common],
                        Node.extension(slice(node.path, common + 1), node.child));
            if (common == path.length)
                branch = Node.branchWithValue(branch.children, value);
            else
                branch = putBranchChild(branch, path[common],
                        Node.leaf(slice(path, common + 1), value));
            return common == 0 ? branch : Node.extension(slice(path, 0, common), branch);
        }

        // BRANCH
        if (path.length == 0) return Node.branchWithValue(node.children, value);
        Node[] children = Arrays.copyOf(node.children, 16);
        children[path[0]] = insert(node.children[path[0]], slice(path, 1), value);
        return Node.branchWithValue(children, node.value);
    }

    private Node putBranchChild(Node branch, int nibble, Node child) {
        Node[] children = Arrays.copyOf(branch.children, 16);
        children[nibble] = child;
        return Node.branchWithValue(children, branch.value);
    }

    private byte[] encode(Node node) {
        if (node.type == Type.LEAF)
            return EthereumRlp.encodeList(List.of(hexPrefix(node.path, true), node.value));
        if (node.type == Type.EXTENSION)
            return EthereumRlp.encodeList(List.of(hexPrefix(node.path, false), reference(node.child)));
        List<byte[]> items = new ArrayList<>(17);
        for (int i = 0; i < 16; i++) items.add(reference(node.children[i]));
        items.add(node.value == null ? new byte[0] : node.value);
        return EthereumRlp.encodeList(items);
    }

    private byte[] reference(Node node) {
        if (node == null) return new byte[0];
        byte[] encoded = encode(node);
        return encoded.length < 32 ? encoded : keccak(encoded);
    }

    private static int[] toNibbles(byte[] key) {
        int[] nibbles = new int[key.length * 2];
        for (int i = 0; i < key.length; i++) {
            int b = Byte.toUnsignedInt(key[i]);
            nibbles[i * 2] = b >>> 4;
            nibbles[i * 2 + 1] = b & 0x0f;
        }
        return nibbles;
    }

    private static byte[] hexPrefix(int[] nibbles, boolean terminal) {
        boolean odd = (nibbles.length & 1) == 1;
        int flag = (terminal ? 2 : 0) + (odd ? 1 : 0);
        byte[] out = new byte[nibbles.length / 2 + 1];
        out[0] = (byte) (flag << 4);
        int index = 0;
        if (odd) {
            out[0] |= (byte) nibbles[0];
            index = 1;
        }
        for (int i = 0; index < nibbles.length; i++, index += 2)
            out[i + 1] = (byte) ((nibbles[index] << 4) | nibbles[index + 1]);
        return out;
    }

    private static int commonPrefix(int[] a, int[] b) {
        int n = Math.min(a.length, b.length);
        int i = 0;
        while (i < n && a[i] == b[i]) i++;
        return i;
    }

    private static int[] slice(int[] value, int from) {
        return Arrays.copyOfRange(value, from, value.length);
    }

    private static int[] slice(int[] value, int from, int to) {
        return Arrays.copyOfRange(value, from, to);
    }

    private static byte[] keccak(byte[] input) {
        return new Keccak.Digest256().digest(input);
    }

    private enum Type {LEAF, EXTENSION, BRANCH}

    private static final class Node {
        final Type type;
        final int[] path;
        final byte[] value;
        final Node child;
        final Node[] children;

        private Node(Type type, int[] path, byte[] value, Node child, Node[] children) {
            this.type = type;
            this.path = path;
            this.value = value;
            this.child = child;
            this.children = children;
        }

        static Node leaf(int[] path, byte[] value) {
            return new Node(Type.LEAF, path, value, null, null);
        }

        static Node extension(int[] path, Node child) {
            return new Node(Type.EXTENSION, path, null, child, null);
        }

        static Node branch() {
            return new Node(Type.BRANCH, null, null, null, new Node[16]);
        }

        static Node branchWithValue(Node[] children, byte[] value) {
            return new Node(Type.BRANCH, null, value, null, children);
        }
    }
}
