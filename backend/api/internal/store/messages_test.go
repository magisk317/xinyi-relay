package store

import (
	"errors"
	"strings"
	"testing"
)

func TestNormalizeTopicName(t *testing.T) {
	cases := []struct {
		name    string
		in      string
		want    string
		wantErr bool
	}{
		{"plain", "up.push", "up.push", false},
		{"trim", "  up.push  ", "up.push", false},
		{"unicode and punctuation", "推送.α-b_c", "推送.α-b_c", false},
		{"empty", "", "", true},
		{"whitespace only", "   ", "", true},
		{"space inside", "up push", "", true},
		{"too long", strings.Repeat("a", maxTopicNameLength+1), "", true},
		{"path separator", "a/b", "", true},
		{"fragment", "a#b", "", true},
		// Query-string delimiters must be rejected: the name round-trips
		// through ?topic=<name> and these would resolve differently.
		{"query start", "a?b", "", true},
		{"ampersand", "a&b", "", true},
		{"equals", "a=b", "", true},
		{"plus", "a+b", "", true},
		{"percent", "a%b", "", true},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got, err := normalizeTopicName(tc.in)
			if tc.wantErr {
				if !errors.Is(err, ErrInvalidTopicName) {
					t.Fatalf("expected ErrInvalidTopicName for %q, got %v", tc.in, err)
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error for %q: %v", tc.in, err)
			}
			if got != tc.want {
				t.Fatalf("normalizeTopicName(%q) = %q, want %q", tc.in, got, tc.want)
			}
		})
	}
}

// Legacy-shaped names (accepted before the query-string hardening) must stay
// usable on lookup paths even though creation now rejects them.
func TestLegacyTopicLookupName(t *testing.T) {
	cases := []struct {
		name    string
		in      string
		want    string
		wantErr bool
	}{
		{"plain", "up.push", "up.push", false},
		{"trim", " a+b ", "a+b", false},
		{"query start", "a?b", "a?b", false},
		{"ampersand", "a&b", "a&b", false},
		{"equals", "a=b", "a=b", false},
		{"plus", "a+b", "a+b", false},
		{"percent", "a%b", "a%b", false},
		// Universal invariants still apply.
		{"empty", "", "", true},
		{"space inside", "up push", "", true},
		{"path separator", "a/b", "", true},
		{"fragment", "a#b", "", true},
		{"control char", "a\tb", "", true},
		{"too long", strings.Repeat("a", maxTopicNameLength+1), "", true},
	}
	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			got, err := legacyTopicLookupName(tc.in)
			if tc.wantErr {
				if !errors.Is(err, ErrInvalidTopicName) {
					t.Fatalf("expected ErrInvalidTopicName for %q, got %v", tc.in, err)
				}
				return
			}
			if err != nil {
				t.Fatalf("unexpected error for %q: %v", tc.in, err)
			}
			if got != tc.want {
				t.Fatalf("legacyTopicLookupName(%q) = %q, want %q", tc.in, got, tc.want)
			}
		})
	}
}

// The modern validator must stay a strict superset of the legacy lookup
// rules: everything creation rejects but lookups accept is exactly the
// historical-shape band that keeps deployed topics unstranded.
func TestNormalizeTopicNameIsStrictSupersetOfLegacy(t *testing.T) {
	for _, in := range []string{"a?b", "a&b", "a=b", "a+b", "a%b"} {
		if _, err := legacyTopicLookupName(in); err != nil {
			t.Fatalf("legacy lookup must accept historical name %q", in)
		}
		if _, err := normalizeTopicName(in); err == nil {
			t.Fatalf("modern creation must reject %q", in)
		}
	}
}
