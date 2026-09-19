package content

import "testing"

// BenchmarkConvert measures the converter over a representative article body.
func BenchmarkConvert(b *testing.B) {
	var fixture = articleFixture
	for i := 0; i < 20; i++ {
		fixture += articleFixture
	}

	b.ReportAllocs()
	b.ResetTimer()
	for i := 0; i < b.N; i++ {
		if _, err := Convert(fixture, fixtureBase); err != nil {
			b.Fatalf("Convert failed: %v", err)
		}
	}
}
