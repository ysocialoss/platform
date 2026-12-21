package broker

import (
	"io"
	"os"
)

func testOut() io.Writer {
	if os.Getenv("BROKER_LOG") != "" {
		return os.Stderr
	}
	return io.Discard
}
