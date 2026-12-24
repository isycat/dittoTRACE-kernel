// The hashes AgainstGlibcTest expects: glibc's own results at each tenth of a degree from -360 to 720.
// cc -O1 tools/maths-reference.c -lm -o reference
// GLIBC_TUNABLES=glibc.cpu.hwcaps=-FMA,-AVX2,-FMA4 ./reference
#include <math.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>

static uint64_t hash;

static void add( double value )
{
    uint64_t bits;
    memcpy( &bits, &value, sizeof bits );
    hash = ( hash ^ bits ) * 0x100000001b3ULL;
    hash ^= hash >> 29;
}

#define HASH( name, value )                                                                        \
    hash = 0xcbf29ce484222325ULL;                                                                  \
    for( int i = -3600; i < 7200; i++ )                                                            \
    {                                                                                              \
        double d = i * 0.1 * ( M_PI / 180 );                                                       \
        (void) d;                                                                                  \
        add( value );                                                                              \
    }                                                                                              \
    printf( "%s %016lx\n", name, hash )

int main( void )
{
    HASH( "sines", sin( d ) );
    HASH( "cosines", cos( d ) );
    HASH( "tangents", tan( d ) );
    HASH( "sinesOfLargeAngles", sin( d * 1e7 ) );
    HASH( "arctangents", atan( d ) );
    HASH( "arcsines", asin( i / 7200.0 ) );
    HASH( "arccosines", acos( i / 7200.0 ) );
    HASH( "directions", atan2( i, d * 37 - 100 ) );
    HASH( "hypotenuses", hypot( i, d * 37 ) );
}
