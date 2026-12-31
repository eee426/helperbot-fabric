package com.vale.helperbot.path;

/**
 * The open set of a search (see {@link LocalPathfinder}): a binary min-heap on f where each node knows its slot, so a
 * cheaper way to a waiting node moves it up in place (a plain priority queue would keep a stale copy for every improvement).
 */
final class NodeHeap {
	private Node[] heap = new Node[1024];
	private int size;

	boolean isEmpty() {
		return size == 0;
	}

	int size() {
		return size;
	}

	void add(Node n) {
		if (size == heap.length) {
			heap = java.util.Arrays.copyOf(heap, size * 2);
		}
		n.heapIndex = size;
		heap[size++] = n;
		up(n.heapIndex);
	}

	/** {@code n} is in the heap and its f just went down. */
	void decreased(Node n) {
		up(n.heapIndex);
	}

	Node poll() {
		Node top = heap[0];
		top.heapIndex = -1;
		Node last = heap[--size];
		heap[size] = null;
		if (size > 0) {
			heap[0] = last;
			last.heapIndex = 0;
			down(0);
		}
		return top;
	}

	private void up(int i) {
		Node n = heap[i];
		while (i > 0) {
			int parent = (i - 1) >>> 1;
			Node p = heap[parent];
			if (p.f <= n.f) {
				break;
			}
			heap[i] = p;
			p.heapIndex = i;
			i = parent;
		}
		heap[i] = n;
		n.heapIndex = i;
	}

	private void down(int i) {
		Node n = heap[i];
		int half = size >>> 1;
		while (i < half) {
			int child = 2 * i + 1;
			Node c = heap[child];
			int right = child + 1;
			if (right < size && heap[right].f < c.f) {
				child = right;
				c = heap[child];
			}
			if (n.f <= c.f) {
				break;
			}
			heap[i] = c;
			c.heapIndex = i;
			i = child;
		}
		heap[i] = n;
		n.heapIndex = i;
	}
}
