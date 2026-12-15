package censor

import "testing"

func TestReplaceMasksOnlySensitiveWords(t *testing.T) {
	f := New([]string{"傻逼", "操你妈", "fuck", "ab", "bc"})

	cases := []struct {
		in   string
		want string
	}{
		{"你好，今天去自习吗？", "你好，今天去自习吗？"},
		{"你好傻逼啊", "你好**啊"},
		{"别骂人，操你妈是不对的", "别骂人，***是不对的"},
		{"please don't say FUCK or Fuck here", "please don't say **** or **** here"},
		{"全角ＦＵＣＫ也要屏蔽", "全角****也要屏蔽"},
		{"重叠测试abc结束", "重叠测试***结束"},
	}

	for _, tc := range cases {
		got := f.Replace(tc.in)
		if got != tc.want {
			t.Errorf("Replace(%q) = %q, want %q", tc.in, got, tc.want)
		}
	}
}

func TestDefaultDictionaryLoadedAndClean(t *testing.T) {
	if Default().Size() < 10000 {
		t.Fatalf("expected embedded dictionary to have >10000 words, got %d", Default().Size())
	}
	if got := Replace("今天约自习吗？明天一起去操场跑步"); got != "今天约自习吗？明天一起去操场跑步" {
		t.Fatalf("unexpected false positive on campus text: %q", got)
	}
	if got := Replace("你真是个傻逼吧"); got != "你真是个**吧" {
		t.Fatalf("expected sensitive word to be masked with stars, got %q", got)
	}
}
