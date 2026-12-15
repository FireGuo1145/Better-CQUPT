package censor

import (
	"bufio"
	_ "embed"
	"strings"
	"sync"
	"unicode"
)

//go:embed words.txt
var embeddedWords string

type node struct {
	children map[rune]*node
	end      bool
}

// Filter is a thread-safe, read-only Trie-based sensitive word masker.
type Filter struct {
	root *node
	size int
}

var (
	defaultOnce   sync.Once
	defaultFilter *Filter
)

// Default returns the embedded sensitive word filter initialized once.
func Default() *Filter {
	defaultOnce.Do(func() {
		defaultFilter = FromReader(strings.NewReader(embeddedWords))
	})
	return defaultFilter
}

// Replace masks every matched sensitive word in text with '*' runes of the same
// length, leaving all other characters untouched.
func Replace(text string) string {
	return Default().Replace(text)
}

// New builds a Filter from a slice of words.
func New(words []string) *Filter {
	f := &Filter{root: &node{}}
	for _, w := range words {
		f.add(w)
	}
	return f
}

// FromReader builds a Filter from a newline-delimited word list.
func FromReader(r *strings.Reader) *Filter {
	f := &Filter{root: &node{}}
	sc := bufio.NewScanner(r)
	for sc.Scan() {
		line := strings.TrimSpace(sc.Text())
		if line == "" || strings.HasPrefix(line, "#") {
			continue
		}
		f.add(line)
	}
	return f
}

// Size returns the number of loaded sensitive words.
func (f *Filter) Size() int {
	if f == nil {
		return 0
	}
	return f.size
}

func normalizeRune(r rune) rune {
	// Full-width ASCII (U+FF01..U+FF5E) -> half-width ASCII.
	if r >= 0xFF01 && r <= 0xFF5E {
		r -= 0xFEE0
	}
	return unicode.ToLower(r)
}

func (f *Filter) add(word string) {
	word = strings.TrimSpace(word)
	if word == "" {
		return
	}
	cur := f.root
	count := 0
	for _, r := range word {
		nr := normalizeRune(r)
		if cur.children == nil {
			cur.children = make(map[rune]*node, 2)
		}
		next, ok := cur.children[nr]
		if !ok {
			next = &node{}
			cur.children[nr] = next
		}
		cur = next
		count++
	}
	if count > 0 && !cur.end {
		cur.end = true
		f.size++
	}
}

// Replace scans text and replaces ONLY matched sensitive words with '*' runes.
func (f *Filter) Replace(text string) string {
	if f == nil || f.root == nil || text == "" {
		return text
	}
	runes := []rune(text)
	n := len(runes)
	if n == 0 {
		return text
	}
	norm := make([]rune, n)
	for i, r := range runes {
		norm[i] = normalizeRune(r)
	}

	var masked []bool
	for i := 0; i < n; i++ {
		cur := f.root
		matchEnd := -1
		for j := i; j < n; j++ {
			next, ok := cur.children[norm[j]]
			if !ok {
				break
			}
			cur = next
			if cur.end {
				matchEnd = j + 1
			}
		}
		if matchEnd > i {
			if masked == nil {
				masked = make([]bool, n)
			}
			for k := i; k < matchEnd; k++ {
				masked[k] = true
			}
		}
	}

	if masked == nil {
		return text
	}
	for i, m := range masked {
		if m {
			runes[i] = '*'
		}
	}
	return string(runes)
}
